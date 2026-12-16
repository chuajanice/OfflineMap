"""No R-tree dependencies in newly generated or converted map packs."""
import pathlib,sqlite3,subprocess,tempfile,unittest,sys,importlib.util
ROOT=pathlib.Path(__file__).resolve().parents[1]
sys.path.insert(0,str(ROOT/'tools'))
from convert_offline_map import convert
class PortablePackTest(unittest.TestCase):
    def test_convert_legacy(self):
        with tempfile.TemporaryDirectory() as d:
            old=pathlib.Path(d)/'old.offlinemap'
            out=pathlib.Path(d)/'portable.offlinemap'
            subprocess.run([sys.executable,str(ROOT/'tools/build_offline_map.py'),str(ROOT/'tests/demo.osm'),str(old),'--title','fixture only'],check=True)
            with sqlite3.connect(old) as db:
                self.assertEqual(db.execute('SELECT count(*) FROM sqlite_master WHERE upper(sql) LIKE "%CREATE VIRTUAL TABLE%"').fetchone()[0],0)
                db.executescript('''
ALTER TABLE feature_bounds RENAME TO old_bounds;
CREATE VIRTUAL TABLE feature_bounds USING rtree(id,minlat,maxlat,minlon,maxlon);
INSERT INTO feature_bounds SELECT * FROM old_bounds;
DROP TABLE old_bounds;
DROP VIEW node_bounds;
CREATE VIRTUAL TABLE node_bounds USING rtree(id,minlat,maxlat,minlon,maxlon);
INSERT INTO node_bounds SELECT id,lat,lat,lon,lon FROM nodes;
''')
                counts={t:db.execute(f'SELECT count(*) FROM {t}').fetchone()[0] for t in ('nodes','edges','places','features')}
            convert(old,out)
            with sqlite3.connect(out) as db:
                self.assertEqual(db.execute("PRAGMA quick_check").fetchone()[0],"ok")
                self.assertEqual(db.execute('SELECT count(*) FROM sqlite_master WHERE upper(sql) LIKE "%CREATE VIRTUAL TABLE%"').fetchone()[0],0)
                for t,count in counts.items():self.assertEqual(db.execute(f'SELECT count(*) FROM {t}').fetchone()[0],count)
                self.assertEqual(db.execute('SELECT count(*) FROM node_bounds').fetchone()[0],counts['nodes'])
                self.assertEqual(db.execute('SELECT count(*) FROM feature_bounds').fetchone()[0],counts['features'])
                self.assertGreater(db.execute("SELECT count(*) FROM nodes WHERE lat BETWEEN 9 AND 11 AND lon BETWEEN 119 AND 121 AND (mode & 1)!=0").fetchone()[0],0)
                self.assertGreater(db.execute("SELECT count(*) FROM feature_bounds b JOIN features f ON f.id=b.id WHERE b.maxlat>=9 AND b.minlat<=11 AND b.maxlon>=119 AND b.minlon<=121 AND f.minzoom<=19").fetchone()[0],0)
