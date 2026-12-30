"""Compare the legacy single-folder read and stable sort with indexed pages on synthetic data."""
import re
import sqlite3
from pathlib import Path
import statistics
import time
import tracemalloc

SOURCE = (Path(__file__).resolve().parents[1] / "app/src/main/kotlin/org/fossify/gallery/index/MediaPages.kt").read_text()
PAGE = int(re.search(r"MEDIA_PAGE_SIZE = (\d+)", SOURCE)[1])
QUERIES = re.findall(r'"(SELECT [^"]+?LIMIT [?])"', SOURCE)
MIGRATION = re.findall(r'db.execSQL\("([^"]+)"\)', Path(__file__).resolve().parents[1].joinpath(
    "app/src/main/kotlin/org/fossify/gallery/index/IndexDatabase.kt").read_text())


def check_storage(db, count):
    query = re.search(r'@Query\("""(SELECT fileKey, folder, full_path, size, type FROM files.*?)"""\)',
                      Path(__file__).resolve().parents[1].joinpath(
                          "app/src/main/kotlin/org/fossify/gallery/index/IndexDatabase.kt").read_text(), re.S)[1]
    # Duplicate sizes must span page boundaries without skips or a quadratic rescan.
    db.execute("UPDATE files SET size = fileKey % 13 WHERE folder = '/a'")
    args = dict(size=2**63-1, before=2**63-1, minimum=3, limit=400)
    plan = db.execute("EXPLAIN QUERY PLAN " + query, args).fetchall()
    assert str(plan).count("SEARCH files USING INDEX index_files_size") == 2 and "TEMP" not in str(plan), plan
    expected = sorted(range(1, count + 1), key=lambda key: (key % 13, key), reverse=True)
    offset = 0
    while rows := db.execute(query, args).fetchall():
        assert [row[0] for row in rows] == expected[offset:offset + len(rows)]
        offset += len(rows)
        args.update(size=rows[-1][3], before=rows[-1][0])
    assert offset == sum(key % 13 >= 3 for key in expected)
    db.execute("INSERT INTO file_digests VALUES('/other/b', 1, 2, 3, 'sample', NULL)")
    assert db.execute("SELECT COUNT(*) FROM file_digests").fetchone()[0] == 1
    db.execute("INSERT INTO duplicate_runs VALUES(1, 123, 'visible', 0)")
    db.execute("INSERT INTO duplicate_albums VALUES('/a', 2)")
    db.execute("INSERT INTO duplicate_files VALUES('/a/b', 'digest', 1, 100, 2, 3, 4, 5)")
    db.execute("INSERT INTO duplicate_reviews VALUES('key', 1)")
    db.execute("SAVEPOINT replacement")
    db.execute("DELETE FROM duplicate_files")
    db.execute("ROLLBACK TO replacement")
    assert db.execute("SELECT COUNT(*) FROM duplicate_files").fetchone()[0] == 1
    db.execute("RELEASE replacement")
    print(count, "storage pages OK", flush=True)


def check_date_orders(db, original):
    assert len(QUERIES) == 8
    for mode, (first, next_page) in enumerate(zip(QUERIES[::2], QUERIES[1::2])):
        expected = sorted(original, key=lambda row: row[7 if mode < 2 else 6], reverse=mode % 2 == 1)
        rows, timing = measure(lambda: db.execute(first, ("/a", PAGE + 1)).fetchall())
        print(len(original), ("taken", "taken desc", "modified", "modified desc")[mode], timing, flush=True)
        for sql in (first, next_page):
            plan = db.execute("EXPLAIN QUERY PLAN " + sql, [0] * sql.count("?")).fetchall()
            assert "SEARCH files" in str(plan) and "TEMP" not in str(plan), plan
        offset = 0
        while rows:
            rows = rows[:PAGE]
            assert rows == expected[offset:offset + PAGE], (mode, offset)
            offset += len(rows)
            key, modified, taken = rows[-1][0], rows[-1][6], rows[-1][7]
            args = ("/a", taken, key, "/a", taken) if mode < 2 else (
                "/a", modified, taken, key, "/a", modified, taken, "/a", modified)
            rows = db.execute(next_page, (*args, PAGE + 1)).fetchall()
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
        CREATE INDEX index_files_folder_last_modified ON files(folder, last_modified);
        CREATE INDEX index_files_folder_date_taken ON files(folder, date_taken);
        CREATE INDEX by_store ON files(media_store_id);
    """)
    db.executemany("INSERT INTO files VALUES(NULL, ?, NULL, ?, ?, ?, ?, ?, ?, 1, 0, 0, 0, ?)",
                   (("/a", f"{i}.jpg", f"/a/{i}.jpg", "/a", i % 37, i % 29, i, i) for i in range(count)))
    db.execute("INSERT INTO files(folder, full_path, date_taken) VALUES('/other', '/other/b', 0)")
    # Upgrade a populated v1 database using the app's migration statements.
    assert len(MIGRATION) == 12
    with db:
        for statement in MIGRATION:
            db.execute(statement)
    expected, legacy = measure(lambda: sorted(db.execute(
        "SELECT * FROM files WHERE folder = ? ORDER BY date_taken, fileKey", ("/a",)), key=lambda r: r[7]))
    assert len(expected) == count and sum(row[0] for row in expected) == count * (count + 1) // 2
    print(count, "legacy", legacy, flush=True)
    check_date_orders(db, expected)
    check_storage(db, count)
    sql = Path(__file__).resolve().parents[1].joinpath(
        "app/src/main/kotlin/org/fossify/gallery/index/IndexDatabase.kt").read_text()
    query = re.search(r'@Query\("""(SELECT files.fileKey, filename, full_path, size, version, aspect, colors .*?)"""', sql, re.S)[1]
    db.execute("INSERT INTO image_signatures VALUES(1, 'v1', 1.25, zeroblob(256))")
    db.execute("INSERT INTO image_scores VALUES('pair', 98)")
    args = dict(folder="/a", after="", type=1)
    plan = db.execute("EXPLAIN QUERY PLAN " + query, args).fetchall()
    assert "SEARCH files USING INDEX by_name" in str(plan) and "TEMP" not in str(plan), plan
    found = 0
    while rows := db.execute(query, args).fetchall():
        for row in rows:
            assert row[2].startswith("/a/")
            assert row[4:] == (("v1", 1.25, bytes(256)) if row[0] == 1 else (None, None, None))
        found += len(rows)
        args["after"] = rows[-1][1]
    assert found == count - count // 13
    print(count, "similarity pages OK", flush=True)
    db.close()


if __name__ == "__main__":
    print("SQLite", sqlite3.sqlite_version)
    for size in (10000, 100000, 500000):
        check(size)
