"""11-29 데이터 작업: 동물원·수족관 종류 나누기 + 당일 온천 넣기.

- clean_attractions.json: 이름으로 ZOO·AQUARIUM (THEME·ATTRACTION 이던 곳, 미술관 제외), onsen_manual.tsv 의 곳은 ONSEN
  (이미 관광지면 종류만, 없으면 clean_facilities.json 의 좌표로 새 관광지)
- build/claude-transfer/onsen_kinds_1129.sql: PC DB 에 같은 변경 (docker cp 후 psql -f)

실행: python3 data/scripts/onsen_and_kinds_1129.py   (프로젝트 폴더에서)
"""
import json
import os
import re
import sys

ROOT = os.getcwd()
ATTR = os.path.join(ROOT, 'data/processed/clean_attractions.json')
FAC = os.path.join(ROOT, 'data/processed/clean_facilities.json')
TSV = os.path.join(ROOT, 'data/scripts/onsen_manual.tsv')
SQL = os.path.join(ROOT, 'build/claude-transfer/onsen_kinds_1129.sql')

ZOO = re.compile(r'動物園|サファリ')
AQUARIUM = re.compile(r'水族館|アクアリウム|海遊館|美ら海|マリンワールド|シーパラダイス|アクアパーク|海響館')
NOT = re.compile(r'美術館')


def q(v):
    return 'NULL' if v is None else "'" + str(v).replace("'", "''") + "'"


def main():
    attractions = json.load(open(ATTR, encoding='utf-8'))
    facilities = {f['osmId']: f for f in json.load(open(FAC, encoding='utf-8'))}
    by_osm = {a['osmId']: a for a in attractions}
    sql = ['BEGIN;']
    zoo = aq = 0
    for a in attractions:
        name = a.get('name') or ''
        if a.get('kind') not in ('THEME', 'ATTRACTION', None) or NOT.search(name):
            continue
        kind = 'AQUARIUM' if AQUARIUM.search(name) else 'ZOO' if ZOO.search(name) else None
        if kind:
            a['kind'] = kind
            zoo += kind == 'ZOO'
            aq += kind == 'AQUARIUM'
            sql.append(f"UPDATE public.attractions SET kind = '{kind}' WHERE osm_id = {q(a['osmId'])};")

    added = changed = 0
    for line in open(TSV, encoding='utf-8'):
        if not line.strip() or line.startswith('#'):
            continue
        osm, city, name, name_ko, pop, _note = line.rstrip('\n').split('\t')
        pop = int(pop)
        if osm in by_osm:
            a = by_osm[osm]
            a['kind'] = 'ONSEN'
            a['nameKo'] = a.get('nameKo') or name_ko
            a['popularity'] = max(a.get('popularity') or 0, pop)
            changed += 1
        else:
            f = facilities.get(osm)
            if f is None:
                print('편의 시설에 없음:', osm, name, file=sys.stderr)
                continue
            a = {'osmId': osm, 'name': name, 'nameJa': None, 'nameEn': f.get('nameEn'), 'nameKo': name_ko,
                 'kind': 'ONSEN', 'lat': f['lat'], 'lng': f['lng'], 'areas': [city + '_onsen_manual'], 'city': city,
                 'wikidata': None, 'popularity': pop, 'openingHours': f.get('openingHours'), 'website': None,
                 'fee': f.get('fee'), 'historyNote': None, 'nightView': False, 'nightInfo': None, 'mustSee': False,
                 'officialInfo': None, 'photo': None}
            attractions.append(a)
            by_osm[osm] = a
            added += 1
        sql.append(
            "INSERT INTO public.attractions (osm_id, name, name_ko, kind, location, city, popularity, opening_hours, must_see, night_view) "
            f"VALUES ({q(osm)}, {q(a['name'])}, {q(a['nameKo'])}, 'ONSEN', ST_SetSRID(ST_MakePoint({a['lng']}, {a['lat']}), 4326), "
            f"{q(a['city'].upper())}, {a['popularity']}, {q(a.get('openingHours'))}, false, false) "
            "ON CONFLICT (osm_id) DO UPDATE SET kind = 'ONSEN', popularity = GREATEST(COALESCE(public.attractions.popularity, 0), EXCLUDED.popularity), "
            "name_ko = COALESCE(public.attractions.name_ko, EXCLUDED.name_ko);")
    sql.append('COMMIT;')
    json.dump(attractions, open(ATTR, 'w', encoding='utf-8'), ensure_ascii=False)
    os.makedirs(os.path.dirname(SQL), exist_ok=True)
    open(SQL, 'w', encoding='utf-8').write('\n'.join(sql) + '\n')
    print(f'zoo {zoo}, aquarium {aq}, onsen kind {changed}, onsen added {added} -> {SQL}')


if __name__ == '__main__':
    main()
