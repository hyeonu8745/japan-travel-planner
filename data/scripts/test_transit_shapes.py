"""transit_shapes_collect 의 잇기·줄이기 시험: python data/scripts/test_transit_shapes.py"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from transit_shapes_collect import shapes_of, simplify, stitch  # noqa: E402


def test_stitch_flips_and_joins():
    a = [(35.0, 135.0), (35.0, 135.01)]
    b = [(35.0, 135.02), (35.0, 135.01)]          # 거꾸로 들어온 way
    c = [(35.0, 135.02), (35.0, 135.03)]
    line = stitch([a, b, c])
    assert line[0] == (35.0, 135.0) and line[-1] == (35.0, 135.03)
    assert len(line) == 4                           # 겹친 끝 점은 한 번


def test_simplify_keeps_corners():
    straight = [(35.0, 135.0 + i * 0.0001) for i in range(20)]
    assert len(simplify(straight)) == 2
    corner = [(35.0, 135.0), (35.0, 135.01), (35.01, 135.01)]
    assert len(simplify(corner)) == 3


def test_shapes_of_skips_platform_ways():
    elements = [
        {"type": "way", "id": 1, "geometry": [{"lat": 35.0, "lon": 135.0}, {"lat": 35.0, "lon": 135.01}]},
        {"type": "way", "id": 2, "geometry": [{"lat": 35.0, "lon": 135.01}, {"lat": 35.01, "lon": 135.01}]},
        {"type": "way", "id": 9, "geometry": [{"lat": 36.0, "lon": 136.0}, {"lat": 36.0, "lon": 136.001}]},
        {"type": "relation", "id": 100, "members": [
            {"type": "node", "ref": 5, "role": "stop"},
            {"type": "way", "ref": 9, "role": "platform"},
            {"type": "way", "ref": 1, "role": ""},
            {"type": "way", "ref": 2, "role": ""}]},
    ]
    shapes = shapes_of(elements)
    assert list(shapes) == ["100"]
    assert shapes["100"][0] == [35.0, 135.0] and shapes["100"][-1] == [35.01, 135.01]


if __name__ == "__main__":
    for name, fn in list(globals().items()):
        if name.startswith("test_"):
            fn()
            print("ok", name)
