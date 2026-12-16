import pathlib,sqlite3,subprocess,tempfile,unittest,sys
ROOT=pathlib.Path(__file__).resolve().parents[1]
class PackTest(unittest.TestCase):
    def test_build_modes_and_search(self):
        with tempfile.TemporaryDirectory() as d:
            path=pathlib.Path(d)/'fixture.offlinemap'
            subprocess.run([sys.executable,str(ROOT/'tools/build_offline_map.py'),str(ROOT/'tests/demo.osm'),str(path),'--title','Synthetic test only'],check=True)
            with sqlite3.connect(path) as con:
                self.assertEqual(con.execute("PRAGMA quick_check").fetchone()[0],"ok")
                self.assertEqual(con.execute("SELECT value FROM metadata WHERE key='format'").fetchone()[0],"1")
                self.assertEqual(con.execute("SELECT count(*) FROM places WHERE name='Fixture Destination'").fetchone()[0],1)
                self.assertEqual(con.execute("SELECT car,bike,walk FROM edges WHERE src=2 AND dst=1").fetchone()[:2],(0,0))
                self.assertGreater(con.execute("SELECT walk FROM edges WHERE src=2 AND dst=1").fetchone()[0],0)
                self.assertEqual(con.execute("SELECT car FROM edges WHERE src=1 AND dst=3").fetchone()[0],0)
                self.assertGreater(con.execute("SELECT walk FROM edges WHERE src=1 AND dst=3").fetchone()[0],0)
                self.assertEqual(con.execute("SELECT count(*) FROM node_bounds").fetchone()[0],4)
                self.assertGreater(con.execute("SELECT count(*) FROM feature_bounds").fetchone()[0],0)
if __name__=='__main__':unittest.main()
