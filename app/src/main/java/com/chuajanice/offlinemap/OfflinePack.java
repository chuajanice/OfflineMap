package com.chuajanice.offlinemap;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.content.Context;
import android.net.Uri;
import java.util.*;
import java.io.*;

final class OfflinePack implements Closeable {
    static final long MAX_BYTES=180L*1024*1024;
    final SQLiteDatabase db; final String title; final double south,west,north,east;
    static final class Feature {final String kind,name;final List<Geo.Point> points;Feature(String k,String n,List<Geo.Point> p){kind=k;name=n;points=p;}}
    OfflinePack(File file){
        db=SQLiteDatabase.openDatabase(file.getAbsolutePath(),null,SQLiteDatabase.OPEN_READONLY|SQLiteDatabase.NO_LOCALIZED_COLLATORS);
        try{
            if(!"1".equals(meta("format")))throw new IllegalArgumentException("Unsupported offline map format");
            title=meta("title");south=Double.parseDouble(meta("south"));west=Double.parseDouble(meta("west"));north=Double.parseDouble(meta("north"));east=Double.parseDouble(meta("east"));
            if(!new Geo.Point(south,west).valid()||!new Geo.Point(north,east).valid()||north<=south||east<=west)throw new IllegalArgumentException("Invalid map bounds");
            for(String table:new String[]{"nodes","edges","places","features","feature_bounds","node_bounds"})try(Cursor c=db.rawQuery("SELECT * FROM "+table+" LIMIT 0",null)){}
        }catch(RuntimeException e){db.close();throw e;}
    }
    String meta(String k){try(Cursor c=db.rawQuery("SELECT value FROM metadata WHERE key=?",new String[]{k})){if(c.moveToFirst())return c.getString(0);throw new IllegalArgumentException("Missing "+k);}}
    boolean contains(Geo.Point p){return p!=null&&p.lat>=south&&p.lat<=north&&p.lon>=west&&p.lon<=east;}
    static File file(Context c){return new File(c.getFilesDir(),"region.offlinemap");}
    static OfflinePack importFile(Context c,Uri uri)throws Exception{
        File tmp=new File(c.getFilesDir(),"region.incoming"),target=file(c);
        try{try(InputStream in=c.getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(tmp)){if(in==null)throw new IOException("Cannot open file");byte[] buf=new byte[65536];int n;long total=0;while((n=in.read(buf))!=-1){total+=n;if(total>MAX_BYTES)throw new IOException("Pack exceeds 180 MB. Use a smaller area.");out.write(buf,0,n);}}try(OfflinePack pack=new OfflinePack(tmp)){try(Cursor ck=pack.db.rawQuery("PRAGMA quick_check(1)",null)){if(!ck.moveToFirst()||!"ok".equals(ck.getString(0)))throw new IOException("Damaged pack");}}
            if(!tmp.renameTo(target))throw new IOException("Cannot install map");return new OfflinePack(target);
        }finally{tmp.delete();}
    }
    List<Geo.Place> search(String q,Geo.Point around){
        List<Geo.Place> out=new ArrayList<>();String needle="%"+q.replace("\\","\\\\").replace("%","\\%").replace("_","\\_")+"%";
        String sql="SELECT name,address,lat,lon FROM places WHERE (name LIKE ? ESCAPE '\\' OR address LIKE ? ESCAPE '\\') ORDER BY CASE WHEN lower(name)=lower(?) THEN 0 ELSE 1 END"+(around==null?"":", ((lat-"+around.lat+")*(lat-"+around.lat+")+(lon-"+around.lon+")*(lon-"+around.lon+"))")+" LIMIT 12";
        try(Cursor c=db.rawQuery(sql,new String[]{needle,needle,q})){while(c.moveToNext())out.add(new Geo.Place(c.getString(0),c.getString(1),new Geo.Point(c.getDouble(2),c.getDouble(3))));}return out;
    }
    List<Feature> features(double s,double w,double n,double e,int zoom){
        List<Feature> out=new ArrayList<>();
        String sql="SELECT f.kind,f.name,f.geometry FROM feature_bounds b JOIN features f ON f.id=b.id WHERE b.maxlat>=? AND b.minlat<=? AND b.maxlon>=? AND b.minlon<=? AND f.minzoom<=? ORDER BY f.minzoom LIMIT 2500";
        int total=0;try(Cursor c=db.rawQuery(sql,new String[]{""+s,""+n,""+w,""+e,""+zoom})){while(total<85000&&c.moveToNext()){String[] nums=c.getString(2).split(";");List<Geo.Point> pts=new ArrayList<>(nums.length);for(String xy:nums){String[] v=xy.split(",");if(v.length==2)pts.add(new Geo.Point(Double.parseDouble(v[0]),Double.parseDouble(v[1])));}total+=pts.size();if(!pts.isEmpty())out.add(new Feature(c.getString(0),c.getString(1),pts));}}return out;
    }
    static int mask(String mode){return mode.equals("auto")?1:mode.equals("bicycle")?2:4;}
    static final class Edge {final long to; final double m,s;Edge(long to,double m,double s){this.to=to;this.m=m;this.s=s;}}
    static final class Step {final long id;final double score,cost;Step(long id,double cost,double score){this.id=id;this.cost=cost;this.score=score;}}
    static final class Way {final List<Long> ids; final Geo.Route route;Way(List<Long> i,Geo.Route r){ids=i;route=r;}}
    Geo.Point node(long id){try(Cursor c=db.rawQuery("SELECT lat,lon FROM nodes WHERE id=?",new String[]{""+id})){if(c.moveToFirst())return new Geo.Point(c.getDouble(0),c.getDouble(1));}throw new IllegalStateException("Missing road node");}
    long nearest(Geo.Point p,int mode)throws IOException{
        double best=Double.POSITIVE_INFINITY;long id=-1;
        for(double span:new double[]{0.002,0.006,0.015}){try(Cursor c=db.rawQuery("SELECT n.id,n.lat,n.lon FROM node_bounds b JOIN nodes n ON n.id=b.id WHERE b.maxlat>=? AND b.minlat<=? AND b.maxlon>=? AND b.minlon<=? AND (n.mode & ?) != 0 LIMIT 5000",new String[]{""+(p.lat-span),""+(p.lat+span),""+(p.lon-span),""+(p.lon+span),""+mode})){while(c.moveToNext()){double d=Geo.distance(p,new Geo.Point(c.getDouble(1),c.getDouble(2)));if(d<best){best=d;id=c.getLong(0);}}}if(best<200)break;}
        if(id<0||best>600)throw new IOException("No mapped road for this travel mode near an endpoint (within 600 m).");
        return id;
    }
    List<Geo.Route> route(Geo.Point from,Geo.Point to,String mode)throws Exception{
        if(!contains(from)||!contains(to))throw new IOException("Both points must be inside the imported map.");
        int mask=mask(mode);long start=nearest(from,mask),end=nearest(to,mask);if(start==end)throw new IOException("Both points snap to the same road node. Select a farther destination.");
        Map<Long,List<Edge>> edges=new HashMap<>();Map<Long,Geo.Point> nodes=new HashMap<>();
        Way primary=find(start,end,mode,mask,edges,nodes,Collections.emptySet());List<Geo.Route> result=new ArrayList<>();result.add(primary.route);Set<String> used=segments(primary.ids);
        try{Way alternate=find(start,end,mode,mask,edges,nodes,used);Set<String> other=segments(alternate.ids);Set<String> common=new HashSet<>(other);common.retainAll(used);if(!other.isEmpty()&&common.size()/(double)Math.min(other.size(),used.size())<0.85&&alternate.route.seconds<=primary.route.seconds*2.2)result.add(alternate.route);}catch(IOException ignored){}
        return result;
    }
    private static String key(long a,long b){return Math.min(a,b)+":"+Math.max(a,b);}
    private static Set<String> segments(List<Long> list){Set<String> out=new HashSet<>();for(int i=1;i<list.size();i++)out.add(key(list.get(i-1),list.get(i)));return out;}
    private Geo.Point cachedNode(long id,Map<Long,Geo.Point> nodes){Geo.Point p=nodes.get(id);if(p==null){p=node(id);nodes.put(id,p);}return p;}
    private Way find(long start,long end,String mode,int mask,Map<Long,List<Edge>> cache,Map<Long,Geo.Point> nodes,Set<String> penalized)throws IOException{
        Geo.Point target=cachedNode(end,nodes);double maxSpeed=mask==1?130/3.6:mask==2?25/3.6:6/3.6;
        PriorityQueue<Step> queue=new PriorityQueue<>(Comparator.comparingDouble(s->s.score));Map<Long,Double> costs=new HashMap<>();Map<Long,Long> prev=new HashMap<>();Map<Long,Edge> selected=new HashMap<>();costs.put(start,0d);queue.add(new Step(start,0,0));int expanded=0;long deadline=System.nanoTime()+18_000_000_000L;
        while(!queue.isEmpty()){Step at=queue.poll();if(at.cost>costs.getOrDefault(at.id,Double.POSITIVE_INFINITY)+0.00001)continue;if(at.id==end)break;if(++expanded>65000||System.nanoTime()>deadline||Thread.currentThread().isInterrupted())throw new IOException("Route is too complex. Try a shorter trip.");
            List<Edge> edges=cache.get(at.id);if(edges==null){edges=new ArrayList<>();String field=mask==1?"car":mask==2?"bike":"walk";try(Cursor c=db.rawQuery("SELECT dst,meters,"+field+" FROM edges WHERE src=? AND "+field+">0",new String[]{""+at.id})){while(c.moveToNext())edges.add(new Edge(c.getLong(0),c.getDouble(1),c.getDouble(2)));}cache.put(at.id,edges);}
            for(Edge e:edges){double cost=at.cost+e.s*(penalized.contains(key(at.id,e.to))?2.8:1);if(cost<costs.getOrDefault(e.to,Double.POSITIVE_INFINITY)){costs.put(e.to,cost);prev.put(e.to,at.id);selected.put(e.to,e);double h=Geo.distance(cachedNode(e.to,nodes),target)/maxSpeed;queue.add(new Step(e.to,cost,cost+h));}}
        }
        if(!prev.containsKey(end))throw new IOException("No connected offline route for this mode.");
        List<Long> ids=new ArrayList<>();List<Geo.Point> pts=new ArrayList<>();double m=0,s=0;long at=end;while(at!=start){ids.add(at);pts.add(cachedNode(at,nodes));Edge e=selected.get(at);m+=e.m;s+=e.s;at=prev.get(at);}ids.add(start);pts.add(cachedNode(start,nodes));Collections.reverse(ids);Collections.reverse(pts);return new Way(ids,new Geo.Route(pts,m,s,mode,"Offline map • estimated"));
    }
    @Override public void close(){db.close();}
}
