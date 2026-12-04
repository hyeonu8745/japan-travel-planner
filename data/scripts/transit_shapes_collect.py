"""
노선 모양 받기 (12-02). 지도에 정류장끼리 직선 대신 실제 선로·도로를 따라 그리려고, data/osm_rail·data/extra 의 노선
(OSM 노선 관계)마다 구성 way 의 좌표를 Overpass 에서 받아 한 줄로 잇는다. 국토수치정보 노선(아이디 m…)은 빼고(모양 없음 → 역을 잇는 선).

    프로젝트 루트에서:  python data/scripts/transit_shapes_collect.py          (받기 + 정리)
    정리만 다시:        python data/scripts/transit_shapes_collect.py --build

출력 (.gitignore, data/osm_rail/)
- raw/shapes_<번호>.json : Overpass 원본 (노선 6개씩, 파일에 적힌 노선은 다음 실행에서 건너뜀 → 끊겨도 이어 받기)
- shapes.json            : {노선 아이디: [[위도, 경도], …]} — 이은 선을 10m 기준으로 줄이고 소수 5자리
그다음 python data/scripts/transit_build.py 가 clean_transit.json 의 노선마다 shape 로 붙이고,
서버 transit 프로필(gradlew bootRun --args="--spring.profiles.active=transit")이 DB 에 넣는다.

공용 서버 3곳(osm_rail_collect.py 와 같은 목록)을 돌려 묻고, 다 실패하면 묶음을 반으로 나눠 다시 묻는다. 출처 표시: "© OpenStreetMap contributors" (ODbL).
"""
import glob
import json
import re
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


# 서버가 쓰지 않는 특급·신칸센(TransitGuide.PAID_EXPRESS 와 같은 말 + 장거리 열차 이름). 12-02: 이런 노선이 수백 km 라
# 받는 데 몇 분씩 걸리고 서버 502 의 원인이었다 → 받지 않는다
PAID_EXPRESS = re.compile(
    "特急|新幹線|ライナー|ロマンスカー|はるか|ラピート|スカイライナー|成田エクスプレス|Shinkansen|Limited Express"
    "|宗谷|はやて|日光|ふじさん"
    "|^(のぞみ|ひかり|こだま|みずほ|さくら|つばめ|はやぶさ|やまびこ|なすの|とき|たにがわ|かがやき|はくたか"
    "|あさま|つるぎ|ソニック|にちりん|ゆふ|ゆふいんの森|かもめ|みどり|ハウステンボス|きらめき|かいおう|サンダーバード|しらさぎ|ひだ|しなの"
    "|くろしお|こうのとり|きのさき|はまかぜ|スーパーはくと|あずさ|かいじ|ひたち|ときわ|踊り子|サフィール踊り子|スペーシア|けごん|きぬ"
    "|ふじかわ|富士回遊|カムイ|すずらん|北斗|ライラック|おおぞら|とかち)")
# 시내에서 자주 타는 것부터: 버스·노면전차·모노레일·지하철 → 철도
MODE_ORDER = {"bus": 0, "trolleybus": 0, "tram": 1, "light_rail": 1, "monorail": 1, "funicular": 1, "subway": 2, "train": 3}


BUS_MAX_SPAN_KM = 60   # 이보다 넓게 퍼진 버스는 고속·야간버스 (千葉京都線 같은 것). 경로 안내에 안 쓰고 받기만 무겁다


def route_ids():
    """모양을 받을 노선: 역(없으면 승강장)이 2개 이상(경로 안내에 쓰는 노선)이고, 특급·고속버스가 아닌 것"""
    files = glob.glob(os.path.join(OSM, "*_routes.json")) + glob.glob(os.path.join(DATA, "extra", "bus_*_routes.json"))
    found = {}
    for path in files:
        stops_path = path.replace("_routes.json", "_stops.json")
        coords = {}
        if os.path.exists(stops_path):
            with open(stops_path, encoding="utf-8") as f:
                for k, v in json.load(f).items():
                    if isinstance(v, dict) and v.get("lat") is not None:
                        coords[str(k)] = (v["lat"], v["lng"])
        with open(path, encoding="utf-8") as f:
            for r in json.load(f):
                rid = str(r.get("id"))
                name = (r.get("nameJa") or r.get("name") or "").strip()
                if not rid.isdigit() or r.get("route") not in MODE_ORDER or PAID_EXPRESS.search(name):
                    continue
                stops = r.get("stops") or r.get("platforms") or []   # 버스는 정류장이 platforms 에만 있는 경우가 많다 (transit_build 와 같게)
                if len(stops) < 2:
                    continue
                if r["route"] in ("bus", "trolleybus"):
                    pts = [coords[str(x)] for x in stops if str(x) in coords]
                    if pts and span_km(pts) > BUS_MAX_SPAN_KM:
                        continue
                found[int(rid)] = MODE_ORDER[r["route"]]
    return sorted(found, key=lambda i: (found[i], i))


def span_km(pts):
    lats = [p[0] for p in pts]
    lngs = [p[1] for p in pts]
    return meters((min(lats), min(lngs)), (max(lats), max(lngs))) / 1000


def downloaded():
    """이미 받은 노선 아이디와 다음 파일 번호 (예전 묶음 파일도 그대로 쓴다)"""
    ids, last = set(), -1
    for path in glob.glob(os.path.join(RAW, "shapes_*.json")):
        with open(path, encoding="utf-8") as f:
            ids.update(json.load(f)["ids"])
        last = max(last, int(os.path.basename(path)[7:10]))
    return ids, last + 1


def query(ids):
    # 관계는 구성원 순서만(태그 없이), way 는 좌표만(skel) → 응답을 가볍게
    return f"[out:json][timeout:90];rel(id:{','.join(map(str, ids))});out skel;way(r);out skel geom qt;"


CLIENT_TIMEOUT = 100   # 초. 긴 노선이 섞여 서버가 오래 붙잡고 있으면(12-02: 5분 기다리다 끊김) 일찍 포기하고 반으로 나눈다


def post(url, q):
    import urllib.parse
    import urllib.request
    body = urllib.parse.urlencode({"data": q}).encode()
    req = urllib.request.Request(url, data=body, headers={"User-Agent": "TabiMate-transit-shapes/1.0", "Accept": "application/json"})
    with urllib.request.urlopen(req, timeout=CLIENT_TIMEOUT) as res:
        text = res.read().decode("utf-8", "replace")
    try:
        return json.loads(text)
    except ValueError:
        # JSON 대신 오류 안내 페이지(HTML)가 온 경우: 대개 "요청이 너무 많다"·"서버가 바쁘다"
        body = re.sub(r"<[^>]+>", " ", text.split("<body", 1)[-1])   # 태그 걷고 본문만 ("rate_limited" 인지 "timed out" 인지)
        body = " ".join(body.split()).removeprefix('>').strip()
        if "Error" in body:
            body = body[body.index("Error"):]   # 앞의 "data included ... openstreetmap.org" 안내는 빼고
        if "timed out" in body or "out of memory" in body:
            raise RuntimeError("heavy " + body[:140])   # 무거운 질의 → 나눠 본다
        raise RuntimeError("busy-page " + body[:140])


BUSY_WAIT = 60      # 초. 어느 서버도 '무겁다(시간 초과)'고 하지 않았는데 다 실패하면 서버 사정 → 나누지 말고 기다렸다 다시


# 공용 서버 3곳 (osm_rail_collect 와 같음). 12-03: VK 미러(maps.mail.ru)는 PC 에서 인증서 확인이 안 돼 뺌
from osm_rail_collect import OVERPASS
BUSY_MAX_WAIT = 600   # 초. 붐빔이 이어지면 10분 간격으로 계속 다시 묻는다 (밤새 켜 두는 용도, 끄려면 Ctrl+C)


def fetch(chunk, label, busy_rounds=0):
    """서버 3곳을 한 번씩 돌려 묻는다. 모두 '붐빔'이면 기다렸다 다시, 시간 초과(노선이 무거움)면 묶음을 반으로 나눠 다시 (노선 하나까지).
    끝내 못 받은 노선은 빼고 돌려준다 (기록하지 않으니 다음 실행 때 다시 묻는다)"""
    heavy = False
    for server in OVERPASS:
        try:
            print(f"    {label} 노선 {len(chunk)}개 묻는 중 ({server.split('/')[2]})", flush=True)
            part = post(server, query(chunk))
            remark = part.get("remark") or ""
            if "runtime error" in remark or "timed out" in remark or "out of memory" in remark:
                raise RuntimeError(remark[:60])
            return part.get("elements", [])
        except Exception as e:
            msg = str(e)
            heavy = heavy or msg.startswith("heavy") or "timed out" in msg   # 질의가 무거워 보이면 나눠 본다
            print(f"    {label} 실패({server.split('/')[2]}: {msg[:160]})")
            time.sleep(5)
    if not heavy:   # 502·429·DB 내려감 등 서버 사정이니 묶음을 나누지 않고 기다린다 (나누면 요청만 늘어난다)
        wait = min(BUSY_WAIT * (2 ** min(busy_rounds, 4)), BUSY_MAX_WAIT)   # 60 → 120 → 240 → 480 → 600 → 600 ...
        print(f"    서버가 모두 붐비거나 내려가 있어요. {wait}초 기다렸다 다시 ({busy_rounds + 1}번째)", flush=True)
        time.sleep(wait)
        return fetch(chunk, label, busy_rounds + 1)
    if len(chunk) == 1:
        print(f"    {label} 노선 {chunk[0]} 못 받음 (다음 실행 때 다시)")
        return []
    half = len(chunk) // 2
    return fetch(chunk[:half], label + "a") + fetch(chunk[half:], label + "b")


def collect():
    os.makedirs(RAW, exist_ok=True)
    done, next_file = downloaded()
    ids = [i for i in route_ids() if i not in done]
    batches = [ids[i:i + BATCH] for i in range(0, len(ids), BATCH)]
    print(f"받은 노선 {len(done)}개, 남은 노선 {len(ids)}개 → {len(batches)}묶음 (버스·노면전차·지하철 먼저, 특급 빼고)")
    for n, chunk in enumerate(batches):
        path = os.path.join(RAW, f"shapes_{next_file + n:03d}.json")
        elements = fetch(chunk, f"shapes {n + 1}/{len(batches)}")
        got = [e["id"] for e in elements if e.get("type") == "relation"]   # 못 받은 노선은 기록하지 않아 다음에 다시 묻는다
        with open(path, "w", encoding="utf-8") as f:
            json.dump({"ids": got, "elements": elements}, f, ensure_ascii=False)
        print(f"  {n + 1}/{len(batches)} 받음 (노선 {len(got)}/{len(chunk)})")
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
