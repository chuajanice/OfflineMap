package com.chuajanice.offlinemap;

import android.animation.*;
import android.content.Context;
import android.graphics.*;
import android.os.*;
import android.util.LruCache;
import android.view.*;
import android.view.animation.DecelerateInterpolator;
import java.util.*;
import java.util.concurrent.*;
import java.net.*;
import java.io.*;

final class MapCanvas extends View {
    interface Listener {void onDestination(Geo.Point p);void onFollow(boolean enabled);}
    final Paint paint=new Paint(3); final Handler main=new Handler(Looper.getMainLooper()); final Listener listener;
    private final ExecutorService tiles=Executors.newFixedThreadPool(2),vector=Executors.newSingleThreadExecutor();
    private final LruCache<String,Bitmap> memory=new LruCache<String,Bitmap>(24*1024*1024){@Override protected int sizeOf(String k,Bitmap b){return b.getAllocationByteCount();}};
    private final Set<String> pending=new HashSet<>();private final Map<String,Long> failed=new HashMap<>();
    private final GestureDetector gestures;private final ScaleGestureDetector scaling;
    private final ColorMatrixColorFilter darkFilter;
    double cx=Geo.x(121.0),cy=Geo.y(13.2),zoom=6;
    boolean dark=false,follow=true;volatile boolean offlineOnly=false,network=true,dead=false;int accent=0xff2266e5;volatile String tileUrl=Services.TILE;String tileCredit="";volatile boolean tileBlocked=false;
    Geo.Point position,display,destination;float accuracy,bearing;boolean hasBearing;
    List<Geo.Route> routes=Collections.emptyList();int selected;OfflinePack pack;List<OfflinePack.Feature> features=Collections.emptyList();
    ValueAnimator markerAnimator;String featureKey="";volatile int featureGeneration;Runnable vectorRequest;
    MapCanvas(Context ctx,Listener listener){
        super(ctx);this.listener=listener;setContentDescription("Interactive map. Drag or pinch to explore; long press to choose a destination.");setFocusable(true);
        ColorMatrix m=new ColorMatrix(new float[]{-.55f,0,0,0,194,0,-.55f,0,0,0,195,0,0,-.55f,0,208,0,0,0,1,0});darkFilter=new ColorMatrixColorFilter(m);
        gestures=new GestureDetector(ctx,new GestureDetector.SimpleOnGestureListener(){
            @Override public boolean onDown(android.view.MotionEvent e){return true;}
            @Override public boolean onScroll(android.view.MotionEvent a,android.view.MotionEvent b,float dx,float dy){if(scaling.isInProgress())return false;setFollow(false);cx+=dx/world();cy+=dy/world();clampCenter();changed();return true;}
            @Override public boolean onDoubleTap(android.view.MotionEvent e){setFollow(false);zoomAt(1,e.getX(),e.getY());return true;}
            @Override public void onLongPress(android.view.MotionEvent e){if(!scaling.isInProgress()){setFollow(false);listener.onDestination(fromScreen(e.getX(),e.getY()));}}
        });
        scaling=new ScaleGestureDetector(ctx,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
            @Override public boolean onScaleBegin(ScaleGestureDetector d){setFollow(false);return true;}
            @Override public boolean onScale(ScaleGestureDetector d){zoomAt(Math.log(d.getScaleFactor())/Math.log(2),d.getFocusX(),d.getFocusY());return true;}
        });
    }
    void theme(boolean dark,int accent){this.dark=dark;this.accent=accent;invalidate();}
    void settings(String url,boolean offline,boolean connected){if(Services.blockedPublicTiles(url))url="";if(!url.equals(tileUrl)){tileUrl=url;tileBlocked=false;memory.evictAll();failed.clear();}if(offlineOnly!=offline||network!=connected)failed.clear();offlineOnly=offline;network=connected;changed();}
    void tileAttribution(String credit){tileCredit=credit;invalidate();}
    void fitRegion(OfflinePack region){
        if(region==null)return;
        if(getWidth()<1||getHeight()<1){post(()->{if(pack==region&&getWidth()>0&&getHeight()>0)fitRegion(region);});return;}
        setFollow(false);double minX=Geo.x(region.west),maxX=Geo.x(region.east),minY=Geo.y(region.north),maxY=Geo.y(region.south);
        cx=(minX+maxX)/2;cy=(minY+maxY)/2;
        double w=Math.max(100,getWidth()-dp(72)),h=Math.max(100,getHeight()-dp(60));
        zoom=Geo.clamp(Math.log(Math.min(w/Math.max(1e-9,maxX-minX),h/Math.max(1e-9,maxY-minY))/baseTile())/Math.log(2),3,18);
        changed();
    }
    void setPack(OfflinePack p){pack=p;features=Collections.emptyList();featureKey="";featureGeneration++;changed();}
    boolean localMap(){return pack!=null&&pack.contains(Geo.point(cx,cy));}
    void setFollow(boolean value){if(follow!=value){follow=value;listener.onFollow(value);}}
    void centerOnMe(){setFollow(true);if(display!=null){cx=Geo.x(display.lon);cy=Geo.y(display.lat);zoom=Math.max(15,zoom);changed();}}
    void center(Geo.Point p,double z){setFollow(false);cx=Geo.x(p.lon);cy=Geo.y(p.lat);zoom=z;changed();}
    void setLocation(Geo.Point p,float accuracy,float bearing,boolean hasBearing){
        boolean first=position==null;position=p;this.accuracy=accuracy;this.bearing=bearing;this.hasBearing=hasBearing;
        if(markerAnimator!=null)markerAnimator.cancel();Geo.Point old=display;
        if(first||old==null||Geo.distance(old,p)>1500){display=p;if(follow){cx=Geo.x(p.lon);cy=Geo.y(p.lat);if(first)zoom=16;}changed();return;}
        markerAnimator=ValueAnimator.ofFloat(0,1);markerAnimator.setDuration(700);markerAnimator.setInterpolator(new DecelerateInterpolator());
        markerAnimator.addUpdateListener(a->{float t=(Float)a.getAnimatedValue();display=new Geo.Point(old.lat+(p.lat-old.lat)*t,old.lon+(p.lon-old.lon)*t);if(follow){cx=Geo.x(display.lon);cy=Geo.y(display.lat);}invalidate();});markerAnimator.start();if(follow)main.postDelayed(()->{if(!dead)changed();},750);
    }
    void showRoutes(List<Geo.Route> r,Geo.Point d,int choice,boolean fit){routes=r;destination=d;selected=choice;if(fit&&r.size()>0)fit();else invalidate();}
    void fit(){
        if(routes.isEmpty()||getWidth()<1||getHeight()<1)return;double minX=1,minY=1,maxX=0,maxY=0;
        for(Geo.Route r:routes)for(Geo.Point p:r.points){double x=Geo.x(p.lon),y=Geo.y(p.lat);minX=Math.min(minX,x);maxX=Math.max(maxX,x);minY=Math.min(minY,y);maxY=Math.max(maxY,y);}
        if(position!=null){minX=Math.min(minX,Geo.x(position.lon));maxX=Math.max(maxX,Geo.x(position.lon));minY=Math.min(minY,Geo.y(position.lat));maxY=Math.max(maxY,Geo.y(position.lat));}
        setFollow(false);cx=(minX+maxX)/2;cy=(minY+maxY)/2;double w=Math.max(100,getWidth()-dp(96)),h=Math.max(100,getHeight()-dp(100));zoom=Geo.clamp(Math.log(Math.min(w/Math.max(1e-9,maxX-minX),h/Math.max(1e-9,maxY-minY))/baseTile())/Math.log(2),3,18);changed();
    }
    float dp(float n){return n*getResources().getDisplayMetrics().density;}
    double baseTile(){return 256*Math.min(2.5,getResources().getDisplayMetrics().density);}
    double world(){return baseTile()*Math.pow(2,zoom);}
    float sx(double lon){return (float)((Geo.x(lon)-cx)*world()+getWidth()/2.0);}
    float sy(double lat){return (float)((Geo.y(lat)-cy)*world()+getHeight()/2.0);}
    Geo.Point fromScreen(float x,float y){return Geo.point(Geo.clamp(cx+(x-getWidth()/2.0)/world(),0,1),cy+(y-getHeight()/2.0)/world());}
    void clampCenter(){cx=Geo.clamp(cx,0,1);cy=Geo.clamp(cy,0,1);}
    void zoomAt(double delta,float x,float y){Geo.Point focus=fromScreen(x,y);zoom=Geo.clamp(zoom+delta,3,19);cx=Geo.x(focus.lon)-(x-getWidth()/2.0)/world();cy=Geo.y(focus.lat)-(y-getHeight()/2.0)/world();clampCenter();changed();}
    void changed(){invalidate();requestFeatures();}
    @Override protected void onSizeChanged(int w,int h,int ow,int oh){super.onSizeChanged(w,h,ow,oh);changed();}
    @Override public boolean onTouchEvent(android.view.MotionEvent e){scaling.onTouchEvent(e);if(!scaling.isInProgress())gestures.onTouchEvent(e);return true;}
    void requestFeatures(){
        if(dead||!localMap()||getWidth()==0||getHeight()==0){if(!localMap()){features=Collections.emptyList();featureKey="";featureGeneration++;}return;}
        final OfflinePack captured=pack;final Geo.Point a=fromScreen(0,getHeight()),b=fromScreen(getWidth(),0);
        int z=(int)Math.floor(zoom);double span=Math.max(.0005,Math.max(b.lat-a.lat,b.lon-a.lon)/3);
        String key=z+":"+Math.round(cx*360/span)+":"+Math.round(cy*360/span);if(key.equals(featureKey))return;featureKey=key;
        int id=++featureGeneration;if(vectorRequest!=null)main.removeCallbacks(vectorRequest);
        vectorRequest=()->vector.execute(()->{if(id!=featureGeneration||dead)return;try{List<OfflinePack.Feature> list=captured.features(a.lat-span,a.lon-span,b.lat+span,b.lon+span,z);main.post(()->{if(!dead&&id==featureGeneration&&pack==captured){features=list;invalidate();}});}catch(Exception ignored){}});
        main.postDelayed(vectorRequest,130);
    }
    @Override protected void onDraw(Canvas c){
        super.onDraw(c);c.drawColor(dark?0xff242b30:0xffe9ede9);
        if(localMap()){drawVector(c);if(features.isEmpty())labelCenter(c,"Zoom in to see local map details");}
        else if(!offlineOnly&&!tileUrl.isEmpty()&&!tileBlocked){drawTiles(c);}
        else {drawGrid(c);labelCenter(c,tileBlocked?"Online provider denied access.\nUse an offline map or check Settings.":pack==null?"Import an offline map\nSettings • Import offline map":"Outside the installed map area");}
        for(int i=routes.size()-1;i>=0;i--)if(i!=selected)drawRoute(c,routes.get(i),dark?0xff73859d:0xff7b94b5,5);
        if(selected>=0&&selected<routes.size())drawRoute(c,routes.get(selected),accent,7);
        if(destination!=null){float x=sx(destination.lon),y=sy(destination.lat);paint.setColor(dark?0xff171f2a:Color.WHITE);c.drawCircle(x,y,dp(10),paint);paint.setColor(0xffdf544c);c.drawCircle(x,y,dp(7),paint);}
        if(display!=null)drawLocation(c);
        drawScale(c);drawAttribution(c);
    }
    void drawGrid(Canvas c){paint.setColor(dark?0xff303a40:0xffd7dedb);paint.setStrokeWidth(1);for(int x=0;x<getWidth();x+=dp(48))c.drawLine(x,0,x,getHeight(),paint);for(int y=0;y<getHeight();y+=dp(48))c.drawLine(0,y,getWidth(),y,paint);}
    void labelCenter(Canvas c,String s){paint.setColor(dark?0xffb5bfc8:0xff64748b);paint.setTextSize(dp(13));paint.setTextAlign(Paint.Align.CENTER);String[] lines=s.split("\\n");for(int i=0;i<lines.length;i++){String line=lines[i];if(paint.measureText(line)>getWidth()-dp(24)){paint.setTextSize(dp(11));}c.drawText(line,getWidth()/2f,getHeight()/2f+(i-(lines.length-1)/2f)*dp(19),paint);}paint.setTextAlign(Paint.Align.LEFT);}
    void drawTiles(Canvas c){
        int z=(int)Math.floor(zoom),n=1<<z;double size=world()/n,centerX=cx*n,centerY=cy*n;
        int x0=(int)Math.floor(centerX-getWidth()/2.0/size),x1=(int)Math.floor(centerX+getWidth()/2.0/size),y0=(int)Math.floor(centerY-getHeight()/2.0/size),y1=(int)Math.floor(centerY+getHeight()/2.0/size);
        boolean any=false;String provider=tileUrl;
        for(int y=Math.max(0,y0);y<=Math.min(n-1,y1);y++)for(int x=Math.max(0,x0);x<=Math.min(n-1,x1);x++){
            String key=z+"/"+x+"/"+y;float left=(float)((x-centerX)*size+getWidth()/2.0),top=(float)((y-centerY)*size+getHeight()/2.0);
            Bitmap tile=memory.get(key);if(tile!=null){any=true;paint.setColorFilter(dark?darkFilter:null);c.drawBitmap(tile,null,new RectF(left,top,left+(float)size+.5f,top+(float)size+.5f),paint);paint.setColorFilter(null);}
            else fetchTile(key,provider,z,x,y);
        }
        if(!any){drawGrid(c);labelCenter(c,network?"Loading map…":"Offline • import a local map to see roads");}
    }
    void fetchTile(String key,String provider,int z,int x,int y){
        String request=provider+"|"+key;
        if(dead||tileBlocked||provider.isEmpty()||Services.blockedPublicTiles(provider)||pending.size()>=14||pending.contains(request)||SystemClock.elapsedRealtime()-failed.getOrDefault(request,-60000L)<15000)return;
        pending.add(request);boolean connected=network;tiles.execute(()->{
            Bitmap bitmap=null;boolean denied=false;
            try{if(dead||offlineOnly||tileBlocked||!provider.equals(tileUrl))throw new IOException("Offline mode or provider changed");String u=provider.replace("{z}",""+z).replace("{x}",""+x).replace("{y}",""+y);HttpURLConnection cn=Services.connection(u);try{cn.setUseCaches(true);if(!connected)cn.setRequestProperty("Cache-Control","only-if-cached,max-stale=2147483647");int code=cn.getResponseCode();if(code==401||code==403||code==429){denied=true;}else if(code==200&&cn.getContentType()!=null&&cn.getContentType().startsWith("image/")){BitmapFactory.Options opts=new BitmapFactory.Options();opts.inPreferredConfig=Bitmap.Config.RGB_565;try(InputStream in=cn.getInputStream()){bitmap=BitmapFactory.decodeStream(in,null,opts);}}}finally{cn.disconnect();}}catch(Exception ignored){}
            Bitmap result=bitmap;boolean blocked=denied;main.post(()->{pending.remove(request);if(dead||!provider.equals(tileUrl))return;if(blocked){tileBlocked=true;memory.evictAll();failed.clear();invalidate();return;}if(tileBlocked)return;if(result!=null){memory.put(key,result);failed.remove(request);}else{if(failed.size()>300)failed.clear();failed.put(request,SystemClock.elapsedRealtime());}invalidate();});
        });
    }
    void drawVector(Canvas c){
        for(OfflinePack.Feature f:features){if(f.points.size()<2||f.kind.startsWith("road"))continue;Path path=path(f.points);boolean polygon=(f.kind.equals("building")||f.kind.equals("water")||f.kind.equals("green"));if(polygon){path.close();paint.setStyle(Paint.Style.FILL);paint.setColor(f.kind.equals("building")?(dark?0xff39434a:0xffd8d4ce):f.kind.equals("water")?(dark?0xff25465c:0xffaad7e9):(dark?0xff30483a:0xffcfe5c9));c.drawPath(path,paint);}else{paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1.5f));paint.setColor(dark?0xff596775:0xffa9b3bd);c.drawPath(path,paint);paint.setStyle(Paint.Style.FILL);}}
        for(OfflinePack.Feature f:features){if(!f.kind.startsWith("road")||f.points.size()<2)continue;boolean mainRoad=f.kind.equals("road_main");Path p=path(f.points);paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);paint.setStyle(Paint.Style.STROKE);paint.setColor(dark?0xff111c24:0xffc5c9c6);paint.setStrokeWidth(dp(mainRoad?8:4));c.drawPath(p,paint);paint.setColor(dark?(mainRoad?0xffa58d65:0xff62727a):(mainRoad?0xfff6dc9f:0xffffffff));paint.setStrokeWidth(dp(mainRoad?5:2.5f));c.drawPath(p,paint);paint.setStyle(Paint.Style.FILL);}
        Set<Long> occupied=new HashSet<>();for(OfflinePack.Feature f:features){if(f.name.isEmpty()||f.points.isEmpty())continue;if(f.points.size()>1&&zoom<15&&!f.kind.equals("road_main"))continue;Geo.Point p=f.points.get(f.points.size()/2);float x=sx(p.lon),y=sy(p.lat);if(x<0||x>getWidth()||y<0||y>getHeight())continue;long cell=((long)(x/dp(100))<<32)+(long)(y/dp(28));if(!occupied.add(cell))continue;paint.setTextSize(dp(f.kind.equals("place")?13:10));paint.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));paint.setTextAlign(Paint.Align.CENTER);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(3));paint.setColor(dark?0xff20272c:0xfff5f6f4);c.drawText(f.name,x,y,paint);paint.setStyle(Paint.Style.FILL);paint.setColor(dark?0xffe1e6e9:0xff384750);c.drawText(f.name,x,y,paint);paint.setTextAlign(Paint.Align.LEFT);paint.setTypeface(Typeface.DEFAULT);}
    }
    Path path(List<Geo.Point> points){Path p=new Path();boolean first=true;for(Geo.Point point:points){float x=sx(point.lon),y=sy(point.lat);if(first){p.moveTo(x,y);first=false;}else p.lineTo(x,y);}return p;}
    void drawRoute(Canvas c,Geo.Route route,int color,int width){Path p=path(route.points);paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);paint.setStyle(Paint.Style.STROKE);paint.setColor(dark?0xffe5eaf0:Color.WHITE);paint.setStrokeWidth(dp(width+3));c.drawPath(p,paint);paint.setColor(color);paint.setStrokeWidth(dp(width));c.drawPath(p,paint);paint.setStyle(Paint.Style.FILL);}
    void drawLocation(Canvas c){float x=sx(display.lon),y=sy(display.lat);float radius=(float)(accuracy*world()/(2*Math.PI*6378137*Math.cos(Math.toRadians(display.lat))));paint.setColor((accent&0x00ffffff)|0x25000000);c.drawCircle(x,y,Math.min(dp(180),Math.max(dp(10),radius)),paint);if(hasBearing){c.save();c.rotate(bearing,x,y);paint.setColor(accent);Path cone=new Path();cone.moveTo(x,y-dp(20));cone.lineTo(x-dp(7),y-dp(5));cone.lineTo(x+dp(7),y-dp(5));cone.close();c.drawPath(cone,paint);c.restore();}paint.setColor(Color.WHITE);c.drawCircle(x,y,dp(9),paint);paint.setColor(accent);c.drawCircle(x,y,dp(6.5f),paint);}
    void drawScale(Canvas c){Geo.Point p=Geo.point(cx,cy);double meters=dp(80)/world()*2*Math.PI*6378137*Math.cos(Math.toRadians(p.lat));double pow=Math.pow(10,Math.floor(Math.log10(meters)));double round=meters/pow>=5?5*pow:meters/pow>=2?2*pow:pow;float px=(float)(dp(80)*round/meters);float x=dp(12),y=getHeight()-dp(34);paint.setColor(dark?0xffeeeeee:0xff344252);paint.setStrokeWidth(dp(2));c.drawLine(x,y,x+px,y,paint);c.drawLine(x,y-dp(4),x,y,paint);c.drawLine(x+px,y-dp(4),x+px,y,paint);paint.setTextSize(dp(10));c.drawText(round>=1000?(round/1000)+" km":(int)round+" m",x,y-dp(5),paint);}
    void drawAttribution(Canvas c){String text=(!localMap()&&!tileUrl.isEmpty()&&!tileBlocked&&!tileCredit.isEmpty())?tileCredit:"© OpenStreetMap contributors";paint.setTextSize(dp(10));while(text.length()>3&&paint.measureText(text)>getWidth()-dp(24))text=text.substring(0,text.length()-4)+"…";float w=paint.measureText(text)+dp(14),y=getHeight()-dp(4);paint.setColor(dark?0xcc16202b:0xddffffff);c.drawRoundRect(new RectF(dp(4),y-dp(16),dp(4)+w,y),dp(5),dp(5),paint);paint.setColor(dark?Color.WHITE:0xff475569);c.drawText(text,dp(10),y-dp(4),paint);}
    void shutdown(){dead=true;if(markerAnimator!=null)markerAnimator.cancel();main.removeCallbacksAndMessages(null);tiles.shutdownNow();vector.shutdownNow();}
}
