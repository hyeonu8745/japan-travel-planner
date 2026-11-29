"""
수집 범위 밖이라 손으로 넣는 식당(restaurants_manual.tsv)에 좌표를 붙여 넣는다 (11-29, 미야지마).

    프로젝트 루트에서:  python data/scripts/add_manual_restaurants.py

- 좌표: 국토지리원 주소 검색 API (tabelog_geocode.py 와 같은 곳, 키 없음). 번지까지 못 찾으면 枝番을 떼고 다시, 그래도 못 찾으면 멈춘다.
- 주소 검색이 번지까지 못 찾는 곳은 tsv 끝 칸(lat, lng)에 좌표를 직접 적는다.
- 다시 실행하면 같은 storeId 는 새 값으로 바꾼다 (json·SQL 모두).
- data/processed/clean_restaurants_tabelog.json 에 더한다 (같은 storeId 가 있으면 바꿈) → 다음 가져오기 때도 들어간다.
- build/claude-transfer/insert_manual_restaurants.sql 을 만든다 (지금 DB 에 넣기용, 같은 store_id 는 새 값으로).
"""
import json
import re
import sys
import time
import urllib.parse
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
TSV = ROOT / "data" / "scripts" / "restaurants_manual.tsv"
JSON = ROOT / "data" / "processed" / "clean_restaurants_tabelog.json"
SQL = ROOT / "build" / "claude-transfer" / "insert_manual_restaurants.sql"
API = "https://msearch.gsi.go.jp/address-search/AddressSearch?q="
HEADERS = {"User-Agent": "TabiMate-student-project/1.0 (geocoding manual restaurants)"}


def budget(text):
    """「￥1,000～￥1,999」 → (1000, 1999), 「～￥999」 → (None, 999)"""
    if not text:
        return None, None
    nums = [int(n.replace(",", "")) for n in re.findall(r"[\d,]+", text)]
    if text.startswith("～"):
        return None, nums[0]
    return (nums[0], nums[1]) if len(nums) >= 2 else (nums[0], None)


def ask(address):
    req = urllib.request.Request(API + urllib.parse.quote(address), headers=HEADERS)
    with urllib.request.urlopen(req, timeout=20) as res:
        results = json.load(res)
    time.sleep(0.5)
    if not results:
        return None
    lng, lat = results[0]["geometry"]["coordinates"]
    return lat, lng, results[0]["properties"].get("title", "")


def is_banchi(title):
    """번지까지 찾았는지 (「宮島町」처럼 동네 이름만이면 섬 한가운데 좌표가 나온다)"""
    return bool(re.search(r"[0-9０-９一二三四五六七八九十]+(番地|番|号)", title))


def geocode(address):
    """번지까지 찾는다. 「553-1」처럼 枝番 때문에 못 찾으면 「553」으로 다시 묻는다"""
    geo = ask(address)
    if geo and is_banchi(geo[2]):
        return geo
    short = re.sub(r"-\d+$", "", address)
    if short != address:
        geo = ask(short)
        if geo and is_banchi(geo[2]):
            return geo
    return None


def sql_text(v):
    if v is None:
        return "NULL"
    if isinstance(v, bool):
        return "true" if v else "false"
    if isinstance(v, (int, float)):
        return str(v)
    return "'" + str(v).replace("'", "''") + "'"


def main():
    rows = []
    for line in TSV.read_text(encoding="utf-8").splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        city, store_id, name, genres, rating, reviews, lunch, dinner, closed, address, station, lat, lng = (line.split("\t") + [""] * 13)[:13]
        rows.append(dict(city=city, storeId=store_id, name=name, genres=genres.split("|"), rating=float(rating),
                         reviewCount=int(reviews), budgetLunch=lunch or None, budgetDinner=dinner or None,
                         closedDays=[d for d in closed.split("|") if d], address=address, nearestStation=station or None,
                         fixed=(float(lat), float(lng), "tsv 좌표") if lat and lng else None))

    data = json.loads(JSON.read_text(encoding="utf-8"))
    # 목록에서 뺀(# 로 막은) 손 입력 식당은 json 에서도 뺀다 (처음 실행 때 잘못된 좌표로 들어간 것 정리)
    wanted = {r["storeId"] for r in rows}
    removed = [x["name"] for x in data if x.get("areas") == ["miyajima_manual"] and x["storeId"] not in wanted]
    data = [x for x in data if not (x.get("areas") == ["miyajima_manual"] and x["storeId"] not in wanted)]
    if removed:
        print("목록에서 뺀 곳을 json 에서도 뺌:", ", ".join(removed))
    have = {r["storeId"] for r in data}
    added, inserts = 0, []
    for r in rows:
        geo = r["fixed"] or geocode(r["address"])   # tsv 에 좌표가 있으면 그것 (주소 검색이 번지까지 못 찾는 곳)
        if geo is None:
            sys.exit(f"번지까지 좌표를 못 찾았어요: {r['name']} {r['address']} → restaurants_manual.tsv 의 주소를 확인해 주세요")
        lat, lng, title = geo
        print(f"{r['name']}: {lat:.6f},{lng:.6f} ({title})")
        lmin, lmax = budget(r["budgetLunch"])
        dmin, dmax = budget(r["budgetDinner"])
        rec = {"storeId": r["storeId"], "name": r["name"],
               "url": f"https://tabelog.com/hiroshima/A3402/{r['storeId']}/", "areas": ["miyajima_manual"],
               "city": r["city"], "lat": lat, "lng": lng, "geoLevel": "banchi", "suspect": False,
               "address": r["address"], "rating": r["rating"], "reviewCount": r["reviewCount"], "genres": r["genres"],
               "budgetLunch": r["budgetLunch"], "budgetLunchMin": lmin, "budgetLunchMax": lmax,
               "budgetDinner": r["budgetDinner"], "budgetDinnerMin": dmin, "budgetDinnerMax": dmax,
               "businessHours": None, "holiday": None, "source": "apify", "closedDays": r["closedDays"],
               "closedIrregular": False, "noRegularHoliday": False, "closedOnHolidays": False,
               "nearestStation": r["nearestStation"], "nearestDistance": None, "reservationOnly": False,
               "smokingAllSeats": False, "koreanMenu": False, "hyakumeiten": False, "awardMedal": None,
               "standingBar": False}
        if r["storeId"] in have:   # 다시 실행하면 좌표 등을 새 값으로 바꾼다
            data = [rec if x["storeId"] == r["storeId"] else x for x in data]
        else:
            data.append(rec)
            added += 1
        muni = re.match(r"^広島県(.+?市)", r["address"])
        values = [rec["storeId"], rec["name"], rec["nearestStation"], None, ",".join(rec["genres"]), rec["rating"],
                  rec["reviewCount"], rec["budgetDinner"], rec["budgetLunch"], dmin, dmax, lmin, lmax, None,
                  rec["address"], "広島", muni.group(1) if muni else None]
        tail = ["HIROSHIMA", "TABELOG", None, "banchi", False, ",".join(rec["closedDays"]) or None,
                False, False, False, False, False, False, False, None, False]
        inserts.append(
            "INSERT INTO public.restaurants (store_id, name, nearest_station, nearest_distance, genre, rating_val, review_cnt, "
            "budget_dinner, budget_lunch, budget_dinner_min, budget_dinner_max, budget_lunch_min, budget_lunch_max, holiday, "
            "address, prefecture, municipalities_1, location, city, source, business_hours, geo_level, location_suspect, "
            "closed_days, closed_irregular, no_regular_holiday, closed_on_holidays, reservation_only, smoking_all_seats, "
            "korean_menu, hyakumeiten, award_medal, standing_bar, created_at, updated_at) VALUES ("
            + ", ".join(sql_text(v) for v in values)
            + f", ST_SetSRID(ST_MakePoint({lng}, {lat}), 4326), "
            + ", ".join(sql_text(v) for v in tail) + ", now(), now()) ON CONFLICT (store_id) DO UPDATE SET "
            "location = EXCLUDED.location, rating_val = EXCLUDED.rating_val, review_cnt = EXCLUDED.review_cnt, "
            "genre = EXCLUDED.genre, budget_lunch = EXCLUDED.budget_lunch, budget_lunch_min = EXCLUDED.budget_lunch_min, "
            "budget_lunch_max = EXCLUDED.budget_lunch_max, budget_dinner = EXCLUDED.budget_dinner, "
            "budget_dinner_min = EXCLUDED.budget_dinner_min, budget_dinner_max = EXCLUDED.budget_dinner_max, "
            "closed_days = EXCLUDED.closed_days, updated_at = now();")

    JSON.write_text(json.dumps(data, ensure_ascii=False, indent=1), encoding="utf-8")
    SQL.parent.mkdir(parents=True, exist_ok=True)
    SQL.write_text("-- 11-29 미야지마 식당 손으로 넣기 (add_manual_restaurants.py 가 만듦)\n" + "\n".join(inserts) + "\n",
                   encoding="utf-8")
    print(f"json 에 {added}곳 더함 (전체 {len(data)}), SQL {len(inserts)}줄 → {SQL}")


if __name__ == "__main__":
    main()
