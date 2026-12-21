"""Compare the legacy single-folder read and stable sort with indexed pages on synthetic data."""
import re
import sqlite3
from pathlib import Path
import statistics
import time
import tracemalloc

SOURCE = (Path(__file__).resolve().parents[1] / "app/src/main/kotlin/org/fossify/gallery/index/MediaPages.kt").read_text()
PAGE = int(re.search(r"MEDIA_PAGE_SIZE = (\d+)", SOURCE)[1])
QUERIES = re.findall(r'"(SELECT \* FROM files WHERE folder = .*?LIMIT [?])"', SOURCE)


FIRST, NEXT = QUERIES[:2]


def check_date_orders(db, original):
    for mode, (first, next_page) in enumerate(zip(QUERIES[::2], QUERIES[1::2])):
        expected = sorted(original, key=lambda row: row[7 if mode < 2 else 6], reverse=mode % 2 == 1)
        rows = db.execute(first, ("/a", PAGE + 1)).fetchall()
        offset = 0
        while rows:
            rows = rows[:PAGE]
            assert rows == expected[offset:offset + PAGE], (mode, offset)
            offset += len(rows)
            last = rows[-1]
            key, modified, taken = last[0], last[6], last[7]
            cursor = [(taken, key), (taken, taken, key), (modified, taken, key), (modified, modified, taken, key)][mode]
            rows = db.execute(next_page, ("/a", *cursor, PAGE + 1)).fetchall()
        assert offset == len(original)


def measure(read):
    read()
    times = []
    for _ in range(5):
        start = time.perf_counter()
        result = read()
        times.append((time.perf_counter() - start) * 1000)
        del result
    tracemalloc.start()
    result = read()
    peak = tracemalloc.get_traced_memory()[1]
    tracemalloc.stop()
    return result, f"{statistics.median(times):.2f} ms / {peak / 1024:.0f} KiB"


def check(count):
    db = sqlite3.connect(":memory:")
    db.executescript("""
        CREATE TABLE files(fileKey INTEGER PRIMARY KEY AUTOINCREMENT, folder TEXT, id INTEGER,
            filename TEXT, full_path TEXT, parent_path TEXT, last_modified INTEGER, date_taken INTEGER,
            size INTEGER, type INTEGER, video_duration INTEGER, is_favorite INTEGER, deleted_ts INTEGER, media_store_id INTEGER);
        CREATE UNIQUE INDEX by_path ON files(full_path);
        CREATE INDEX by_name ON files(folder, filename);
        CREATE INDEX by_modified ON files(folder, last_modified);
        CREATE INDEX by_taken ON files(folder, date_taken);
        CREATE INDEX by_store ON files(media_store_id);
    """)
    db.executemany("INSERT INTO files VALUES(NULL, ?, NULL, ?, ?, ?, ?, ?, ?, 1, 0, 0, 0, ?)",
                   (("/a", f"{i}.jpg", f"/a/{i}.jpg", "/a", i % 37, i % 29, i, i) for i in range(count)))
    db.execute("INSERT INTO files(folder, full_path, date_taken) VALUES('/other', '/other/b', 0)")
    if count == 10000:
        print("SQLite", sqlite3.sqlite_version)
        for sql, args in [(FIRST, ("/a", PAGE + 1)), (NEXT, ("/a", 0, 1, PAGE + 1))]:
            plan = db.execute("EXPLAIN QUERY PLAN " + sql, args).fetchall()
            print(plan)
            assert "by_taken" in str(plan) and "TEMP" not in str(plan)
    expected, legacy = measure(lambda: sorted(db.execute("SELECT * FROM files WHERE folder IN (?)", ("/a",)), key=lambda r: r[7]))
    if count == 10000:
        assert len(QUERIES) == 8
        check_date_orders(db, expected)
    rows, first = measure(lambda: db.execute(FIRST, ("/a", PAGE + 1)).fetchall())
    print(count, "legacy", legacy, "first", first, flush=True)
    offset = 0
    while rows:
        rows = rows[:PAGE]
        assert rows == expected[offset:offset + PAGE]
        offset += len(rows)
        rows = db.execute(NEXT, ("/a", rows[-1][7], rows[-1][0], PAGE + 1)).fetchall()
    assert offset == count
    db.close()


if __name__ == "__main__":
    for size in (10000, 100000, 500000):
        check(size)
