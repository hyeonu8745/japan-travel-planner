"""
노선 모양 받기 (12-02). 지도에 정류장끼리 직선 대신 실제 선로·도로를 따라 그리려고, data/osm_rail·data/extra 의 노선
(OSM 노선 관계)마다 구성 way 의 좌표를 Overpass 에서 받아 한 줄로 잇는다. 국토수치정보 노선(아이디 m…)은 빼고(모양 없음 → 역을 잇는 선).

    프로젝트 루트에서:  python data/scripts/transit_shapes_collect.py          (받기 + 정리)
    정리만 다시:        python data/scripts/transit_shapes_collect.py --build

출력 (.gitignore, data/osm_rail/)
- raw/shapes_<번호>.json : Overpass 원본 (노선 6개씩, 받은 묶음은 다음 실행에서 건너뜀 → 끊겨도 이어 받기)
- shapes.json            : {노선 아이디: [[위도, 경도], …]} — 이은 선을 10m 기준으로 줄이고 소수 5자리
그다음 python data/scripts/transit_build.py 가 clean_transit.json 의 노선마다 shape 로 붙이고,
서버 transit 프로필(gradlew bootRun --args="--spring.profiles.active=transit")이 DB 에 넣는다.

공용 서버 3곳(osm_rail_collect.py 와 같은 목록)을 돌려 묻고, 다 실패하면 묶음을 반으로 나눠 다시 묻는다. 출처 표시: "© OpenStreetMap contributors" (ODbL).
"""
import glob
import json
import math
import os
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
DATA = os.path.join(ROOT, "data")
OSM = os.path.join(DATA, "osm_rail")
RAW = os.path.join(OSM, "raw")
OUT = os.path.join(OSM, "shapes.json")
BATCH = 6            # 12-02: 30개씩은 긴 JR 노선 좌표가 커서 서버가 502 → 작게, 그래도 실패하면 반으로 나눠 다시
TOLERANCE_M = 10
TRACK_ROLES = {"", "forward", "backward", "main", "route"}   # 승강장(platform)·정류장(stop) 아닌 선로·도로


def route_ids():
    files = glob.glob(os.path.join(OSM, "*_routes.json")) + glob.glob(os.path.join(DATA, "extra", "bus_*_routes.json"))
    ids = set()
    for path in files:
        with open(path, encoding="utf-8") as f:
            for r in json.load(f):
                rid = str(r.get("id"))
                if rid.isdigit():
                    ids.add(int(rid))
    return sorted(ids)


def query(ids):
    # 관계는 구성원 순서만(태그 없이), way 는 좌표만(skel) → 응답을 가볍게
    return f"[out:json][timeout:180];rel(id:{','.join(map(str, ids))});out skel;way(r);out skel geom qt;"


def fetch(chunk, label):
    """서버 3곳을 한 번씩 돌려 묻고, 다 실패하면 묶음을 반으로 나눠 다시 (노선 하나까지). 끝내 못 받은 노선은 빼고 돌려준다"""
    from osm_rail_collect import OVERPASS, post
    for attempt in range(2):
        for server in OVERPASS:
            try:
                part = post(server, {"data": query(chunk)})
                remark = part.get("remark") or ""
                if "runtime error" in remark or "timed out" in remark or "out of memory" in remark:
                    raise RuntimeError(remark[:60])
                return part.get("elements", [])
            except Exception as e:
                print(f"    {label} 실패({server.split('/')[2]}: {str(e)[:60]})")
                time.sleep(5)
        time.sleep(20)
    if len(chunk) == 1:
        print(f"    {label} 노선 {chunk[0]} 못 받음 (역을 잇는 선으로)")
        return []
    half = len(chunk) // 2
    return fetch(chunk[:half], label + "a") + fetch(chunk[half:], label + "b")


def collect():
    os.makedirs(RAW, exist_ok=True)
    ids = route_ids()
    batches = [ids[i:i + BATCH] for i in range(0, len(ids), BATCH)]
    print(f"노선 {len(ids)}개 → {len(batches)}묶음")
    for n, chunk in enumerate(batches):
        path = os.path.join(RAW, f"shapes_{n:03d}.json")
        if os.path.exists(path):
            continue
        elements = fetch(chunk, f"shapes {n + 1}/{len(batches)}")
        with open(path, "w", encoding="utf-8") as f:
            json.dump({"ids": chunk, "elements": elements}, f, ensure_ascii=False)
        print(f"  {n + 1}/{len(batches)} 받음 ({len(elements)})")
        time.sleep(1)


def meters(a, b):
    lat = math.radians((a[0] + b[0]) / 2)
    return math.hypot((a[0] - b[0]) * 111_320, (a[1] - b[1]) * 111_320 * math.cos(lat))


def stitch(pieces):
    """way 좌표 목록을 관계 순서대로 한 줄로. 앞 줄 끝에 가까운 쪽 끝을 붙이고, 필요하면 뒤집는다"""
    line = []
    for seg in pieces:
        if len(seg) < 2:
            continue
        if not line:
            line = list(seg)
            continue
        options = [
            (meters(line[-1], seg[0]), "tail", seg),
            (meters(line[-1], seg[-1]), "tail", seg[::-1]),
            (meters(line[0], seg[-1]), "head", seg),
            (meters(line[0], seg[0]), "head", seg[::-1]),
        ]
        _, side, oriented = min(options, key=lambda o: o[0])
        if side == "tail":
            line += oriented[1:] if meters(line[-1], oriented[0]) < 1 else oriented
        else:
            line = (oriented[:-1] if meters(oriented[-1], line[0]) < 1 else oriented) + line
    return line


def simplify(points, tolerance=TOLERANCE_M):
    """Douglas-Peucker (미터 기준)"""
    if len(points) < 3:
        return points
    keep = [False] * len(points)
    keep[0] = keep[-1] = True
    stack = [(0, len(points) - 1)]
    while stack:
        s, e = stack.pop()
        a, b = points[s], points[e]
        best, idx = 0.0, -1
        for i in range(s + 1, e):
            d = segment_distance(points[i], a, b)
            if d > best:
                best, idx = d, i
        if idx >= 0 and best > tolerance:
            keep[idx] = True
            stack += [(s, idx), (idx, e)]
    return [p for p, k in zip(points, keep) if k]


def segment_distance(p, a, b):
    lat0 = math.radians(a[0])
    ax, ay = a[1] * 111_320 * math.cos(lat0), a[0] * 111_320
    bx, by = b[1] * 111_320 * math.cos(lat0), b[0] * 111_320
    px, py = p[1] * 111_320 * math.cos(lat0), p[0] * 111_320
    dx, dy = bx - ax, by - ay
    if dx == 0 and dy == 0:
        return math.hypot(px - ax, py - ay)
    t = max(0.0, min(1.0, ((px - ax) * dx + (py - ay) * dy) / (dx * dx + dy * dy)))
    return math.hypot(px - (ax + t * dx), py - (ay + t * dy))


def shapes_of(elements):
    """Overpass 원본 → {관계 아이디: 이은 선}"""
    ways = {e["id"]: [(g["lat"], g["lon"]) for g in e.get("geometry", [])] for e in elements if e["type"] == "way"}
    out = {}
    for rel in (e for e in elements if e["type"] == "relation"):
        pieces = [ways[m["ref"]] for m in rel.get("members", [])
                  if m["type"] == "way" and m.get("role", "") in TRACK_ROLES and m["ref"] in ways]
        line = simplify(stitch(pieces))
        if len(line) >= 2:
            out[str(rel["id"])] = [[round(lat, 5), round(lng, 5)] for lat, lng in line]
    return out


def build():
    shapes = {}
    for path in sorted(glob.glob(os.path.join(RAW, "shapes_*.json"))):
        with open(path, encoding="utf-8") as f:
            shapes.update(shapes_of(json.load(f)["elements"]))
    with open(OUT, "w", encoding="utf-8", newline="\n") as f:
        json.dump(shapes, f, ensure_ascii=False)
    points = sum(len(v) for v in shapes.values())
    print(f"노선 모양 {len(shapes)}개, 점 {points}개 -> {OUT}")


if __name__ == "__main__":
    if "--build" not in sys.argv:
        collect()
    build()
