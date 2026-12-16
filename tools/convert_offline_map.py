#!/usr/bin/env python3
"""Convert an R-tree OfflineMap v1 database to portable ordinary SQLite indexes.
Preserves original map content and does not change the input file.
Run with a SQLite build that has R-tree support if the source uses R-tree.
"""
import argparse, os, sqlite3, shutil, tempfile
from pathlib import Path

LIMIT=180*1024*1024
def convert(source, destination):
    source=Path(source).resolve(); destination=Path(destination).resolve()
    if source==destination or destination.exists(): raise ValueError("Choose a new output filename.")
    destination.parent.mkdir(parents=True,exist_ok=True)
    fd,t=tempfile.mkstemp(prefix='portable-',dir=destination.parent);os.close(fd)
    try:
        shutil.copyfile(source,t)
        with sqlite3.connect(t) as db:
            if db.execute("SELECT value FROM metadata WHERE key='format'").fetchone()!=('1',):
                raise ValueError('Not an OfflineMap v1 pack')
            sql=db.execute("SELECT sql FROM sqlite_master WHERE name='feature_bounds'").fetchone()
            if not sql: raise ValueError('Missing feature bounds')
            if 'VIRTUAL TABLE' in sql[0].upper():
                db.executescript("""
CREATE TABLE new_feature_bounds(id INTEGER PRIMARY KEY,minlat REAL NOT NULL,maxlat REAL NOT NULL,minlon REAL NOT NULL,maxlon REAL NOT NULL);
INSERT INTO new_feature_bounds SELECT id,minlat,maxlat,minlon,maxlon FROM feature_bounds;
DROP TABLE feature_bounds;
DROP TABLE node_bounds;
ALTER TABLE new_feature_bounds RENAME TO feature_bounds;
CREATE VIEW node_bounds AS SELECT id,lat AS minlat,lat AS maxlat,lon AS minlon,lon AS maxlon FROM nodes;
""")
            db.execute("CREATE INDEX IF NOT EXISTS nodes_lat_lon ON nodes(lat,lon)")
            db.execute("CREATE INDEX IF NOT EXISTS feature_bounds_extent ON feature_bounds(minlat,maxlat,minlon,maxlon)")
            db.execute("INSERT OR REPLACE INTO metadata VALUES('spatial_index','portable-btree')")
            db.commit()
            if db.execute('PRAGMA integrity_check').fetchone()!=('ok',):raise ValueError('Integrity check failed')
            db.execute('VACUUM')
        if os.path.getsize(t)>LIMIT:raise ValueError('Converted file exceeds 180 MiB; use a smaller area.')
        os.replace(t,destination)
        print(f'Created {destination} ({destination.stat().st_size:,} bytes)')
    finally:
        if os.path.exists(t):os.unlink(t)
if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('source');p.add_argument('destination')
    a=p.parse_args();convert(a.source,a.destination)
