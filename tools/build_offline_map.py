#!/usr/bin/env python3
"""Build a small, local OfflineMap SQLite pack from OpenStreetMap XML.
For large .pbf extracts use osmium extract (bounding box) and osmium cat first.
"""
import argparse
import math
import os
import sqlite3
import tempfile
import xml.etree.ElementTree as ET
from pathlib import Path
from collections import defaultdict

MAX_NODES=350_000
MAX_EDGES=650_000
MAX_FILE=180*1024*1024
CAR_SPEED={'motorway':100,'trunk':70,'primary':55,'secondary':45,'tertiary':35,
           'unclassified':30,'residential':25,'living_street':12,'service':15,'road':20}
MAJOR={'motorway','trunk','primary','secondary','tertiary'}
FOOT={'footway','pedestrian','path','steps','track','cycleway','living_street','residential','service','unclassified','primary','secondary','tertiary','road'}
BIKE=FOOT-{'steps'}
PRIVATE={'no','private','destination','customers','delivery','agricultural','forestry','permit'}
SCHEMA="""
PRAGMA journal_mode=OFF;
PRAGMA synchronous=OFF;
CREATE TABLE metadata(key TEXT PRIMARY KEY,value TEXT NOT NULL);
CREATE TABLE nodes(id INTEGER PRIMARY KEY,lat REAL NOT NULL,lon REAL NOT NULL,mode INTEGER NOT NULL);
CREATE INDEX nodes_lat_lon ON nodes(lat,lon);
CREATE VIEW node_bounds AS SELECT id,lat AS minlat,lat AS maxlat,lon AS minlon,lon AS maxlon FROM nodes;
CREATE TABLE edges(src INTEGER,dst INTEGER,meters REAL,car REAL,bike REAL,walk REAL);
CREATE INDEX edges_src ON edges(src);
CREATE TABLE places(id INTEGER PRIMARY KEY,name TEXT,address TEXT,lat REAL,lon REAL);
CREATE TABLE features(id INTEGER PRIMARY KEY,kind TEXT,name TEXT,geometry TEXT,minzoom INTEGER);
CREATE TABLE feature_bounds(id INTEGER PRIMARY KEY,minlat REAL NOT NULL,maxlat REAL NOT NULL,minlon REAL NOT NULL,maxlon REAL NOT NULL);
CREATE INDEX feature_bounds_extent ON feature_bounds(minlat,maxlat,minlon,maxlon);
"""

def distance(a,b):
    x,y=map(math.radians,a); u,v=map(math.radians,b)
    h=math.sin((u-x)/2)**2+math.cos(x)*math.cos(u)*math.sin((v-y)/2)**2
    return 6371000*2*math.asin(math.sqrt(min(1,h)))

def tags(el): return {t.attrib['k']:t.attrib['v'] for t in el.findall('tag')}

def read_osm(path):
    nodes, ways, relations={},[],[]
    # Root is periodically cleared to avoid keeping XML elements in memory.
    events=ET.iterparse(path,events=('start','end'))
    _,root=next(events)
    for event,el in events:
        if event!='end': continue
        if el.tag=='node':
            node_id=int(el.attrib['id']); lat=float(el.attrib['lat']);lon=float(el.attrib['lon'])
            if not (-85.051129<=lat<=85.051129 and -180<=lon<=180): raise ValueError('Out of range coordinates')
            nodes[node_id]=((lat,lon),tags(el))
            if len(nodes)>MAX_NODES: raise ValueError('Extract exceeds node limit. Crop to a smaller town or district.')
        elif el.tag=='way':
            ways.append((int(el.attrib['id']),[int(n.attrib['ref']) for n in el.findall('nd')],tags(el)))
        elif el.tag=='relation':
            relations.append(([(n.attrib.get('type'),int(n.attrib['ref']),n.attrib.get('role','')) for n in el.findall('member')],tags(el)))
        elif el.tag!='bounds': continue
        root.clear()
    return nodes,ways,relations

def address(t):
    return ', '.join(dict.fromkeys(t[k] for k in ('addr:housenumber','addr:street','addr:barangay','addr:suburb','addr:city','addr:municipality','addr:province','addr:state','addr:country') if t.get(k)))

def mode_access(t, key, default):
    val=t.get(key,t.get('access',''))
    return False if val in PRIVATE else True if val in ('yes','designated','permissive','official') else default

def speeds(t):
    road=t.get('highway',''); speed=CAR_SPEED.get(road.replace('_link',''),0)
    # Conservative defaults; no motor traffic on ways not in the car list.
    if not mode_access(t,'motorcar',mode_access(t,'motor_vehicle',mode_access(t,'vehicle',speed>0))) or not speed:speed=0
    if speed and t.get('maxspeed','').isdigit():speed=max(5,min(130,int(t['maxspeed'])))
    bike=15 if road in BIKE and mode_access(t,'bicycle',mode_access(t,'vehicle',True)) else 0
    walk=4.5 if road in FOOT and mode_access(t,'foot',True) else 0
    if t.get('surface') in ('gravel','unpaved','dirt','ground','sand'):speed=min(speed,20);bike=min(bike,10)
    if road=='steps':walk=min(walk,2)
    return speed,bike,walk

def build(source,output,title):
    nodes,ways,relations=read_osm(source)
    if not nodes:raise ValueError('Extract contains no nodes.')
    south=min(p[0][0] for p in nodes.values());north=max(p[0][0] for p in nodes.values())
    west=min(p[0][1] for p in nodes.values());east=max(p[0][1] for p in nodes.values())
    if south>=north or west>=east:raise ValueError('Extract must cover an area.')
    output=Path(output);output.parent.mkdir(parents=True,exist_ok=True)
    if output.exists():raise FileExistsError(f'{output} already exists; choose another filename')
    fd,tmp=tempfile.mkstemp(prefix='offlinemap-',dir=output.parent);os.close(fd)
    db=None
    try:
        db=sqlite3.connect(tmp);db.executescript(SCHEMA)
        db.executemany('INSERT INTO metadata VALUES (?,?)',[(k,str(v)) for k,v in dict(format=1,spatial_index='portable-btree',title=title,south=south,north=north,west=west,east=east,attribution='© OpenStreetMap contributors; ODbL 1.0').items()])
        def feature(kind,name,pts,zoom):
            if not pts:return
            # Split lengthy polylines so a single draw never contains huge geometry.
            if len(pts)>1500 and kind.startswith('road'):
                for i in range(0,len(pts)-1,1499):feature(kind,name,pts[i:i+1500],zoom)
                return
            if len(pts)>5000:pts=pts[::math.ceil(len(pts)/5000)]+[pts[-1]]
            geo=';'.join(f'{a:.7f},{b:.7f}' for a,b in pts)
            i=db.execute('INSERT INTO features(kind,name,geometry,minzoom) VALUES(?,?,?,?)',(kind,name[:200],geo,zoom)).lastrowid
            db.execute('INSERT INTO feature_bounds VALUES(?,?,?,?,?)',(i,min(p[0] for p in pts),max(p[0] for p in pts),min(p[1] for p in pts),max(p[1] for p in pts)))
        def place(name,t,p,zoom,display=True):
            if not name:return
            db.execute('INSERT INTO places(name,address,lat,lon) VALUES(?,?,?,?)',(name[:200],address(t),*p))
            if display:feature('place',name,[p],zoom)
        for p,t in nodes.values():
            name=t.get('name','')
            if name or t.get('addr:housenumber'):
                level=t.get('place','');z=7 if level in ('country','state','region') else 9 if level in ('city','town') else 12 if level in ('village','suburb','quarter','neighbourhood','hamlet') else 16
                place(name or (t.get('addr:housenumber','')+' '+t.get('addr:street','')).strip(),t,p,z)
        edge_count=0;masks=defaultdict(int);way_by_id={}
        for wid,refs,t in ways:
            way_by_id[wid]=(refs,t)
            pts=[nodes[i][0] for i in refs if i in nodes];road=t.get('highway','');name=t.get('name','')
            if len(pts)<2:continue
            p=pts[len(pts)//2]
            if road:
                major=road.replace('_link','') in MAJOR;feature('road_main' if major else 'road',name,pts,10 if major else 14)
                if name:place(name,t,p,15,False)
                car,bike,walk=speeds(t)
                one=t.get('oneway','yes' if t.get('junction')=='roundabout' or road=='motorway' else 'no')
                bike_one=t.get('oneway:bicycle',one)
                for a,b in zip(refs,refs[1:]):
                    if a not in nodes or b not in nodes or a==b:continue
                    m=distance(nodes[a][0],nodes[b][0])
                    if not m:continue
                    for reverse in (False,True):
                        src,dst=(b,a) if reverse else (a,b)
                        def permits(rule):return rule not in ('yes','1','true') if reverse else rule!='-1'
                        costs=[m/(speed/3.6) if speed>0 and allowed else 0 for speed,allowed in ((car,permits(one)),(bike,permits(bike_one)),(walk,permits(t.get('oneway:foot','no'))))]
                        mask=sum((1<<i) for i,c in enumerate(costs) if c>0)
                        if not mask:continue
                        # Avoid routing through explicitly blocked barrier nodes for vehicles.
                        def allowed_node(id,mode,default):
                            tag=nodes[id][1]; barrier=tag.get('barrier','')
                            return mode_access(tag,mode,default and barrier not in ('gate','lift_gate','bollard','block','chain','fence','wall'))
                        if costs[0] and not all(allowed_node(i,'motor_vehicle',True) for i in (src,dst)):costs[0]=0
                        if costs[1] and not all(allowed_node(i,'bicycle',True) for i in (src,dst)):costs[1]=0
                        if costs[2] and not all(mode_access(nodes[i][1],'foot',True) for i in (src,dst)):costs[2]=0
                        mask=sum((1<<i) for i,c in enumerate(costs) if c>0)
                        if not mask:continue
                        masks[src]|=mask;masks[dst]|=mask
                        db.execute('INSERT INTO edges VALUES(?,?,?,?,?,?)',(src,dst,m,*costs));edge_count+=1
                        if edge_count>MAX_EDGES:raise ValueError('Too many routing edges. Crop to a smaller area.')
            elif t.get('building') and refs[0]==refs[-1]:
                feature('building',name,pts,16)
                if name:place(name,t,p,17,False)
            elif (t.get('natural')=='water' or t.get('water')) and refs[0]==refs[-1]:feature('water',name,pts,12)
            elif (t.get('leisure')=='park' or t.get('landuse') in ('forest','grass','recreation_ground') or t.get('natural')=='wood') and refs[0]==refs[-1]:feature('green',name,pts,13)
            elif name:place(name,t,p,15)
        # Administrative and named multipolygon relations: give searchable labels using the member geometry.
        for members,t in relations:
            name=t.get('name','')
            if not name or t.get('boundary')!='administrative':continue
            labels=[nodes[i][0] for kind,i,role in members if kind=='node' and role in ('label','admin_centre') and i in nodes]
            points=[]
            for kind,wid,role in members:
                if kind=='way' and wid in way_by_id:
                    refs,wt=way_by_id[wid];points.extend(nodes[i][0] for i in refs if i in nodes)
            if not points and not labels:continue
            p=labels[0] if labels else ((min(x[0] for x in points)+max(x[0] for x in points))/2,(min(x[1] for x in points)+max(x[1] for x in points))/2)
            try:level=int(t.get('admin_level','10'))
            except ValueError:level=10
            place(name,t,p,7 if level<=4 else 10 if level<=6 else 12 if level<=8 else 14)
        for i,mask in masks.items():
            a,b=nodes[i][0];db.execute('INSERT INTO nodes VALUES(?,?,?,?)',(i,a,b,mask))
        if not edge_count:raise ValueError('No routable roads found in the extract.')
        db.commit();db.close();db=None
        if os.path.getsize(tmp)>MAX_FILE:raise ValueError('Pack exceeds 180 MB. Crop to a smaller area.')
        os.replace(tmp,output)
        print(f'Created {output} ({len(masks):,} routing nodes; {edge_count:,} directed edges)')
    finally:
        if db:db.close()
        if os.path.exists(tmp):os.unlink(tmp)

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('source',help='Small .osm XML extract');p.add_argument('output',help='Destination .offlinemap file');p.add_argument('--title',required=True)
    a=p.parse_args()
    try:build(a.source,a.output,a.title)
    except (ValueError,OSError,sqlite3.Error,ET.ParseError) as e:p.exit(1,f'Error: {e}\n')
