package com.chuajanice.offlinemap;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public final class MainActivity extends Activity implements LocationListener,MapCanvas.Listener {
    static final int PERMISSION=10,IMPORT=11;
    final Handler main=new Handler(Looper.getMainLooper());
    final ExecutorService work=Executors.newSingleThreadExecutor();
    final ExecutorService searchWork=Executors.newSingleThreadExecutor();
    android.content.SharedPreferences prefs; LocationManager manager; Location latest; MapCanvas map; OfflinePack pack;
    boolean dark,busy,searchBusy,tracking=false,importing=false; volatile boolean offlineOnly,connected,destroyed; int accent,background,card,ink,muted,outline;
    String mode="auto",tileEndpoint,tileCredit,searchEndpoint,routeEndpoint,status="Waiting for GPS";
    Geo.Place destination;List<Geo.Route> routes=Collections.emptyList();int chosen=0,requestId=0,searchId=0;
    LinearLayout root,routePanel,modeRow; FrameLayout mapFrame; TextView gpsText,networkText,followButton,progressText; EditText query; AlertDialog settingsDialog; String currentQuery="";
    Runnable tick=new Runnable(){public void run(){if(destroyed)return;boolean now=Services.online(MainActivity.this);if(now!=connected){connected=now;map.settings(tileEndpoint,offlineOnly||!prefs.getBoolean("intro",false),connected);}updateStatus();main.postDelayed(this,3000);}};
    int dp(float v){return Math.round(v*getResources().getDisplayMetrics().density);}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);prefs=getSharedPreferences("offline_map",MODE_PRIVATE);dark=prefs.getBoolean("dark",false);accent=prefs.getInt("accent",0xff2266e5);offlineOnly=prefs.getBoolean("offline",true);
        tileEndpoint=prefs.getString("tile",Services.TILE);tileCredit=prefs.getString("tile_credit","");if(Services.blockedPublicTiles(tileEndpoint)){tileEndpoint="";tileCredit="";prefs.edit().putString("tile","").putString("tile_credit","").apply();}searchEndpoint=prefs.getString("search",Services.SEARCH);routeEndpoint=prefs.getString("route",Services.ROUTE);Services.installCache(this);
        connected=Services.online(this);manager=(LocationManager)getSystemService(LOCATION_SERVICE);map=new MapCanvas(this,this);map.tileAttribution(tileCredit);map.settings(tileEndpoint,offlineOnly||!prefs.getBoolean("intro",false),connected);
        buildUi();loadPack();loadSaved();main.post(tick);
        if(!prefs.getBoolean("intro",false))new AlertDialog.Builder(this,dark?android.R.style.Theme_Material_Dialog_Alert:android.R.style.Theme_Material_Light_Dialog_Alert).setTitle("Welcome to OfflineMap").setMessage("Import a local map in Settings to see roads and follow your GPS without internet. Online destination search and routing are optional and send coordinates to OpenStreetMap-based services. Online map tiles require your own authorized provider. No account is required.").setPositiveButton("Enable online search",(d,w)->{offlineOnly=false;prefs.edit().putBoolean("intro",true).putBoolean("offline",false).apply();map.settings(tileEndpoint,false,connected);permission();}).setNegativeButton("Offline only",(d,w)->{offlineOnly=true;prefs.edit().putBoolean("intro",true).putBoolean("offline",true).apply();map.settings(tileEndpoint,true,connected);updateStatus();permission();}).setCancelable(false).show();
        else permission();
    }
    void palette(){
        background=dark?0xff111923:0xfff5f7fa;card=dark?0xff1b2633:Color.WHITE;ink=dark?0xfff3f6fb:0xff16263a;muted=dark?0xffa9b7c5:0xff63758a;outline=dark?0xff364555:0xffe2e8f0;
        getWindow().setStatusBarColor(card);getWindow().setNavigationBarColor(card);getWindow().getDecorView().setSystemUiVisibility(dark?0:View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
    }
    GradientDrawable shape(int c,int radius,int border){GradientDrawable d=new GradientDrawable();d.setColor(c);d.setCornerRadius(dp(radius));if(border!=0)d.setStroke(dp(1),border);return d;}
    TextView text(String s,int size,int c,boolean bold){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(c);t.setIncludeFontPadding(false);if(bold)t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));return t;}
    LinearLayout column(){LinearLayout v=new LinearLayout(this);v.setOrientation(LinearLayout.VERTICAL);return v;}
    LinearLayout row(){LinearLayout v=new LinearLayout(this);v.setOrientation(LinearLayout.HORIZONTAL);v.setGravity(Gravity.CENTER_VERTICAL);return v;}
    void add(LinearLayout p,View v,int w,int h,int mt){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(w<0?w:dp(w),h<0?h:dp(h));lp.topMargin=dp(mt);p.addView(v,lp);}
    TextView button(String title,boolean primary,Runnable action){
        TextView b=text(title,14,primary?contrast(accent):ink,true);b.setGravity(Gravity.CENTER);b.setMinHeight(dp(46));b.setPadding(dp(12),dp(7),dp(12),dp(7));b.setBackground(shape(primary?accent:card,13,primary?0:outline));b.setClickable(true);b.setFocusable(true);b.setOnClickListener(v->action.run());return b;
    }
    int contrast(int color){double r=Color.red(color)/255d,g=Color.green(color)/255d,b=Color.blue(color)/255d;return .2126*r+.7152*g+.0722*b>.56?0xff111827:Color.WHITE;}
    void weight(LinearLayout p,View v,int h,boolean margin){LinearLayout.LayoutParams l=new LinearLayout.LayoutParams(0,dp(h),1);if(margin)l.leftMargin=dp(8);p.addView(v,l);}
    void buildUi(){
        palette();if(query!=null)currentQuery=query.getText().toString();if(map.getParent()!=null)((android.view.ViewGroup)map.getParent()).removeView(map);
        root=column();root.setBackgroundColor(background);setContentView(root);
        LinearLayout header=column();header.setPadding(dp(16),dp(10),dp(16),dp(12));header.setBackgroundColor(card);
        LinearLayout top=row();LinearLayout name=column();add(name,text("OfflineMap",24,ink,true),-1,-2,0);networkText=text("",12,muted,false);add(name,networkText,-1,-2,5);top.addView(name,new LinearLayout.LayoutParams(0,-2,1));add(top,button(dark?"Light mode":"Dark mode",false,()->{dark=!dark;prefs.edit().putBoolean("dark",dark).apply();buildUi();}),-2,42,0);
        TextView settings=button("Settings",false,this::settings);LinearLayout.LayoutParams sl=new LinearLayout.LayoutParams(-2,dp(42));sl.leftMargin=dp(6);top.addView(settings,sl);add(header,top,-1,-2,0);
        LinearLayout searchRow=row();query=new EditText(this);query.setText(currentQuery);query.setSingleLine(true);query.setTextSize(15);query.setTextColor(ink);query.setHintTextColor(muted);query.setHint("Enter a destination");query.setPadding(dp(14),dp(8),dp(10),dp(8));query.setBackground(shape(background,13,outline));query.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);query.setImeOptions(EditorInfo.IME_ACTION_SEARCH);query.setOnEditorActionListener((v,action,event)->{if(action==EditorInfo.IME_ACTION_SEARCH){search();return true;}return false;});searchRow.addView(query,new LinearLayout.LayoutParams(0,dp(48),1));TextView sb=button("Search",true,this::search);LinearLayout.LayoutParams sbl=new LinearLayout.LayoutParams(dp(85),dp(48));sbl.leftMargin=dp(8);searchRow.addView(sb,sbl);add(header,searchRow,-1,-2,14);
        gpsText=text("",12,muted,false);add(header,gpsText,-1,-2,9);add(root,header,-1,-2,0);
        mapFrame=new FrameLayout(this);mapFrame.addView(map,new FrameLayout.LayoutParams(-1,-1));root.addView(mapFrame,new LinearLayout.LayoutParams(-1,0,1));map.theme(dark,accent);
        LinearLayout mapControls=column();TextView plus=button("+",false,()->map.zoomAt(1,map.getWidth()/2f,map.getHeight()/2f));plus.setTextSize(23);plus.setContentDescription("Zoom in");add(mapControls,plus,46,46,0);TextView minus=button("−",false,()->map.zoomAt(-1,map.getWidth()/2f,map.getHeight()/2f));minus.setTextSize(23);minus.setContentDescription("Zoom out");add(mapControls,minus,46,46,6);followButton=button("GPS",map.follow,()->{permission();map.centerOnMe();if(latest==null)toast("Waiting for GPS; try an open outdoor area.");});followButton.setPadding(dp(2),0,dp(2),0);followButton.setTextSize(12);followButton.setSingleLine(true);followButton.setContentDescription("Follow my live location");add(mapControls,followButton,46,46,12);
        FrameLayout.LayoutParams mc=new FrameLayout.LayoutParams(dp(46),-2,Gravity.END|Gravity.TOP);mc.setMargins(0,dp(12),dp(12),0);mapFrame.addView(mapControls,mc);
        routePanel=column();routePanel.setPadding(dp(16),dp(12),dp(16),dp(10));routePanel.setBackgroundColor(card);add(root,routePanel,-1,-2,0);renderRoutes();updateStatus();root.setFocusableInTouchMode(true);root.requestFocus();
    }
    void updateStatus(){
        if(networkText==null)return;String net=offlineOnly?"Offline only":connected?"Online services":"Offline";networkText.setText(importing?"Preparing offline map…":net+"  •  "+(pack!=null?pack.title:"No map installed"));networkText.setTextColor(offlineOnly||!connected?muted:accent);
        if(latest!=null){long age=(SystemClock.elapsedRealtimeNanos()-latest.getElapsedRealtimeNanos())/1_000_000_000L;gpsText.setText((age>30?"Last location • "+age+"s ago":"GPS/location • ±"+Math.round(latest.getAccuracy())+" m")+(map.follow?"  •  Following":"  •  Exploring"));}else gpsText.setText(status+"  •  Tap GPS to locate");
    }
    void renderRoutes(){
        routePanel.removeAllViews();progressText=null;if(destination==null){add(routePanel,text("Where are you going?",19,ink,true),-1,-2,0);add(routePanel,text("Search for a place or long-press the map to choose a destination.",13,muted,false),-1,-2,6);LinearLayout actions=row();weight(actions,button("My location",true,()->{permission();map.centerOnMe();}),46,false);weight(actions,button("Offline maps",false,this::settings),46,true);add(routePanel,actions,-1,-2,12);return;}
        LinearLayout title=row();LinearLayout names=column();TextView n=text(destination.name,18,ink,true);n.setMaxLines(2);add(names,n,-1,-2,0);if(!destination.address.isEmpty()){TextView a=text(destination.address,12,muted,false);a.setMaxLines(2);add(names,a,-1,-2,4);}title.addView(names,new LinearLayout.LayoutParams(0,-2,1));add(title,button("Clear",false,this::clearRoute),-2,40,0);add(routePanel,title,-1,-2,0);
        modeRow=row();String[] ids={"auto","pedestrian","bicycle"},labels={"Drive","Walk","Bike"};for(int i=0;i<3;i++){String m=ids[i];weight(modeRow,button(labels[i],mode.equals(m),()->{if(busy){toast("Please wait for the current route request.");return;}mode=m;requestRoute();}),40,i>0);}add(routePanel,modeRow,-1,-2,10);
        if(busy)add(routePanel,text("Finding road routes…",14,muted,false),-1,-2,10);
        else if(routes.isEmpty()){add(routePanel,text(latest==null?"Waiting for your location.":"No route selected. Choose a travel mode or retry.",13,muted,false),-1,-2,8);add(routePanel,button("Find route",true,this::requestRoute),-1,42,8);}
        else{
            Geo.Route active=routes.get(chosen);HorizontalScrollView sc=new HorizontalScrollView(this);sc.setHorizontalScrollBarEnabled(false);LinearLayout cards=row();
            for(int i=0;i<routes.size();i++){int idx=i;Geo.Route r=routes.get(i);LinearLayout item=column();item.setPadding(dp(12),dp(9),dp(12),dp(9));item.setBackground(shape(chosen==i?(dark?0xff293a4e:0xffedf4ff):background,12,chosen==i?accent:outline));add(item,text(i==0?"Fastest estimate":"Alternative "+i,11,chosen==i?accent:muted,true),-1,-2,0);add(item,text(formatTime(r.seconds)+"  ·  "+formatDistance(r.meters),15,ink,true),-1,-2,5);item.setOnClickListener(v->{chosen=idx;map.showRoutes(routes,destination.point,chosen,false);renderRoutes();});item.setContentDescription((i==0?"Fastest estimate":"Alternative "+i)+", "+formatTime(r.seconds)+", "+formatDistance(r.meters));item.setFocusable(true);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(176),-2);if(i>0)lp.leftMargin=dp(8);cards.addView(item,lp);}
            sc.addView(cards);add(routePanel,sc,-1,-2,10);TextView source=text(active.source+"  •  "+(routes.size()==1?"No other route returned":routes.size()+" routes"),11,muted,false);add(routePanel,source,-1,-2,8);
            LinearLayout actions=row();weight(actions,button(tracking?"Stop following":"Start tracking",true,()->{tracking=!tracking;if(tracking){getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);permission();map.centerOnMe();}else{getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);map.setFollow(false);}renderRoutes();}),43,false);weight(actions,button("Overview",false,()->map.fit()),43,true);weight(actions,button("Refresh",false,this::requestRoute),43,true);add(routePanel,actions,-1,-2,9);
            if(tracking){progressText=text("",12,muted,true);add(routePanel,progressText,-1,-2,7);updateProgress();}
        }
    }
    void updateProgress(){
        if(progressText==null||latest==null||routes.isEmpty()||destination==null)return;
        Geo.Point p=point(latest);Geo.Route active=routes.get(chosen);double d=Geo.remaining(active,p);double deviation=Double.POSITIVE_INFINITY;
        for(int i=1;i<active.points.size();i++)deviation=Math.min(deviation,Geo.segmentDistance(p,active.points.get(i-1),active.points.get(i)));
        progressText.setText(Geo.distance(p,destination.point)<25?"You are near your destination.":deviation>Math.max(80,latest.getAccuracy()*2)?"Off route • tap Refresh if needed":formatDistance(d)+" remaining (approx.)");
    }
    String formatTime(double sec){long min=Math.max(1,Math.round(sec/60));return min>=60?(min/60)+"h "+(min%60)+"m":min+" min";}
    String formatDistance(double m){return m<1000?Math.round(m)+" m":String.format(Locale.US,"%.1f km",m/1000);}
    void toast(String s){if(!destroyed)Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    void alert(String title,String msg){if(!destroyed&&!isFinishing())new AlertDialog.Builder(this,dark?android.R.style.Theme_Material_Dialog_Alert:android.R.style.Theme_Material_Light_Dialog_Alert).setTitle(title).setMessage(msg).setPositiveButton("OK",null).show();}
    boolean allowed(){return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED||checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED;}
    void permission(){if(!allowed()){requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION},PERMISSION);}else{startLocation();if(!manager.isProviderEnabled(LocationManager.GPS_PROVIDER)&&!manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER))new AlertDialog.Builder(this,dark?android.R.style.Theme_Material_Dialog_Alert:android.R.style.Theme_Material_Light_Dialog_Alert).setTitle("Device location is off").setMessage("Enable location to track where you are. GPS works without mobile data.").setPositiveButton("Open location settings",(d,w)->{try{startActivity(new Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS));}catch(Exception ignored){}}).setNegativeButton("Later",null).show();}}
    @Override public void onRequestPermissionsResult(int code,String[] p,int[] g){super.onRequestPermissionsResult(code,p,g);if(code==PERMISSION){if(allowed())startLocation();else{status="Location permission denied";updateStatus();}}}
    @Override protected void onResume(){super.onResume();if(allowed())startLocation();}
    @Override protected void onPause(){super.onPause();if(manager!=null)manager.removeUpdates(this);}
    void startLocation(){if(!allowed()||manager==null)return;boolean requested=false;for(String provider:new String[]{LocationManager.GPS_PROVIDER,LocationManager.NETWORK_PROVIDER})try{if(manager.isProviderEnabled(provider)){if(latest==null){Location last=manager.getLastKnownLocation(provider);if(last!=null&&SystemClock.elapsedRealtimeNanos()-last.getElapsedRealtimeNanos()<60_000_000_000L)onLocationChanged(last);}manager.requestLocationUpdates(provider,1000,1,this);requested=true;}}catch(SecurityException|IllegalArgumentException ignored){}if(!requested){status="Turn on device Location";updateStatus();}}
    Geo.Point point(Location l){return new Geo.Point(l.getLatitude(),l.getLongitude());}
    @Override public void onLocationChanged(Location l){
        if(!point(l).valid())return;if(latest!=null&&l.getElapsedRealtimeNanos()<latest.getElapsedRealtimeNanos())return;
        if(latest!=null&&l.getAccuracy()>100&&latest.getAccuracy()<35&&l.getElapsedRealtimeNanos()-latest.getElapsedRealtimeNanos()<20_000_000_000L)return;
        boolean first=latest==null;latest=l;map.setLocation(point(l),l.getAccuracy(),l.getBearing(),l.hasBearing()&&l.getSpeed()>.5);updateStatus();if(first&&destination!=null&&routes.isEmpty()&&!busy)requestRoute();else if(tracking&&routes.size()>0)updateProgress();
    }
    @Override public void onProviderEnabled(String p){startLocation();}
    @Override public void onProviderDisabled(String p){status="Location provider unavailable";updateStatus();}
    @Override public void onStatusChanged(String p,int state,Bundle extras){}
    @Override public void onFollow(boolean enabled){if(followButton!=null){followButton.setBackground(shape(enabled?accent:card,13,enabled?0:outline));followButton.setTextColor(enabled?contrast(accent):ink);}updateStatus();}
    @Override public void onDestination(Geo.Point p){new AlertDialog.Builder(this,dark?android.R.style.Theme_Material_Dialog_Alert:android.R.style.Theme_Material_Light_Dialog_Alert).setTitle("Route to this point?").setMessage(String.format(Locale.US,"%.5f, %.5f",p.lat,p.lon)).setPositiveButton("Route here",(d,w)->selectPlace(new Geo.Place("Dropped pin",String.format(Locale.US,"%.5f, %.5f",p.lat,p.lon),p))).setNegativeButton("Cancel",null).show();}
    void search(){
        String value=query.getText().toString().trim();if(value.isEmpty()){toast("Enter a place name or coordinates.");return;}if(value.length()>160){toast("Use a shorter search.");return;}
        ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(query.getWindowToken(),0);query.clearFocus();
        String[] pair=value.split(",");if(pair.length==2)try{Geo.Point pt=new Geo.Point(Double.parseDouble(pair[0].trim()),Double.parseDouble(pair[1].trim()));if(pt.valid()){selectPlace(new Geo.Place("Coordinates",value,pt));return;}}catch(NumberFormatException ignored){}
        if(searchBusy){toast("Search already in progress.");return;}searchBusy=true;int token=++searchId;Geo.Point around=latest==null?null:point(latest);boolean online=connected&&!offlineOnly;String endpoint=searchEndpoint;OfflinePack local=pack;toast("Searching for "+value);
        searchWork.execute(()->{List<Geo.Place> result=new ArrayList<>();String error=null;try{if(local!=null)result.addAll(local.search(value,around));if(result.isEmpty()&&online&&!offlineOnly){String key="search:"+Integer.toHexString((endpoint+"|"+value.toLowerCase(Locale.ROOT)+"|"+(around==null?"":Math.round(around.lat*10)+","+Math.round(around.lon*10))).hashCode());String cache=prefs.getString(key,null);if(cache!=null){JSONArray a=new JSONArray(cache);for(int i=0;i<a.length();i++){JSONObject x=a.getJSONObject(i);result.add(new Geo.Place(x.getString("n"),x.getString("a"),new Geo.Point(x.getDouble("lat"),x.getDouble("lon"))));}}else{result.addAll(Services.search(endpoint,value,around));JSONArray arr=new JSONArray();for(Geo.Place p:result)arr.put(new JSONObject().put("n",p.name).put("a",p.address).put("lat",p.point.lat).put("lon",p.point.lon));if(!result.isEmpty()){android.content.SharedPreferences.Editor ed=prefs.edit();int count=0;for(String cached:prefs.getAll().keySet())if(cached.startsWith("search:")&&++count>40)ed.remove(cached);ed.putString(key,arr.toString()).apply();}}}}catch(Exception e){error=e.getMessage();}
            List<Geo.Place> places=result;String message=error;main.post(()->{searchBusy=false;if(destroyed||token!=searchId)return;if(places.isEmpty()){alert("No places found",message!=null?message:online?"Try a more specific name, such as the barangay and municipality.":"Import a local map covering the place, or search with coordinates.");return;}String[] rows=new String[places.size()];for(int i=0;i<rows.length;i++){Geo.Place p=places.get(i);rows[i]=p.name+(p.address.isEmpty()?"":"\n"+p.address);}new AlertDialog.Builder(this,dark?android.R.style.Theme_Material_Dialog_Alert:android.R.style.Theme_Material_Light_Dialog_Alert).setTitle("Choose destination").setItems(rows,(d,i)->selectPlace(places.get(i))).setNegativeButton("Cancel",null).show();});});
    }
    void selectPlace(Geo.Place place){requestId++;busy=false;tracking=false;getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);destination=place;routes=Collections.emptyList();chosen=0;currentQuery=place.name;query.setText(place.name);map.showRoutes(routes,place.point,0,false);map.center(place.point,15);requestRoute();}
    void clearRoute(){requestId++;busy=false;tracking=false;getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);destination=null;routes=Collections.emptyList();chosen=0;map.showRoutes(routes,null,0,false);query.setText("");new File(getFilesDir(),"route.json").delete();renderRoutes();}
    void requestRoute(){
        if(destination==null)return;if(busy){toast("Please wait for the current route request.");return;}int token=++requestId;boolean sameMode=!routes.isEmpty()&&routes.get(chosen).mode.equals(mode);if(!sameMode){routes=Collections.emptyList();chosen=0;map.showRoutes(routes,destination.point,0,false);new File(getFilesDir(),"route.json").delete();}
        if(latest==null){busy=false;permission();renderRoutes();return;}
        if(SystemClock.elapsedRealtimeNanos()-latest.getElapsedRealtimeNanos()>120_000_000_000L){busy=false;toast("Your location is stale. Wait for a fresh GPS fix.");renderRoutes();return;}
        final Geo.Place dest=destination;final Geo.Point from=point(latest);final String selectedMode=mode,endpoint=routeEndpoint;final boolean online=connected&&!offlineOnly;final OfflinePack local=pack;
        busy=true;renderRoutes();work.execute(()->{List<Geo.Route> result=null;String error=null;
            try{if(online&&!offlineOnly){try{result=Services.route(endpoint,from,dest.point,selectedMode);}catch(Exception e){if(local!=null&&local.contains(from)&&local.contains(dest.point))result=local.route(from,dest.point,selectedMode);else throw e;}}else if(local!=null)result=local.route(from,dest.point,selectedMode);else throw new IOException("Internet is unavailable. Import a local map for new routes, or connect online.");}catch(Exception e){error=e.getMessage();}
            List<Geo.Route> found=result;String problem=error;main.post(()->{if(destroyed||token!=requestId)return;busy=false;if(found==null||found.isEmpty()){renderRoutes();alert("Route unavailable",problem==null?"No route found for this mode.":problem);return;}routes=found;chosen=0;map.showRoutes(routes,dest.point,0,!tracking);renderRoutes();saveRoute();});});
    }
    void saveRoute(){try{String data=Services.saveRoutes(routes,destination);if(data.length()>4*1024*1024)return;File tmp=new File(getFilesDir(),"route.tmp");try(FileOutputStream out=new FileOutputStream(tmp)){out.write(data.getBytes("UTF-8"));}tmp.renameTo(new File(getFilesDir(),"route.json"));}catch(Exception ignored){}}
    void loadSaved(){File f=new File(getFilesDir(),"route.json");if(!f.exists()||f.length()>4*1024*1024)return;try{byte[] bytes=new byte[(int)f.length()];try(DataInputStream in=new DataInputStream(new FileInputStream(f))){in.readFully(bytes);}JSONObject o=new JSONObject(new String(bytes,"UTF-8"));Geo.Place place=new Geo.Place(o.getString("name"),o.getString("address"),new Geo.Point(o.getDouble("lat"),o.getDouble("lon")));if(!place.point.valid())return;List<Geo.Route> saved=Services.loadRoutes(o);if(saved.isEmpty())return;destination=place;routes=saved;mode=saved.get(0).mode;query.setText(place.name);map.showRoutes(routes,place.point,0,false);map.post(()->map.fit());renderRoutes();}catch(Exception ignored){}}
    void loadPack(){File f=OfflinePack.file(this);if(!f.exists())return;work.execute(()->{try{OfflinePack loaded=OfflinePack.openInstalled(this);main.post(()->{if(destroyed){loaded.close();return;}pack=loaded;map.setPack(loaded);if(latest!=null&&loaded.contains(point(latest)))map.centerOnMe();else if(routes.isEmpty())map.fitRegion(loaded);updateStatus();});}catch(Exception e){main.post(()->toast("Could not load offline map."));}});}
    void settings(){
        LinearLayout box=column();box.setPadding(dp(20),dp(8),dp(20),dp(12));add(box,text("Appearance",16,ink,true),-1,-2,4);
        Switch theme=new Switch(this);theme.setText("Dark mode");theme.setTextColor(ink);theme.setChecked(dark);add(box,theme,-1,42,6);
        add(box,text("Accent color",13,muted,true),-1,-2,8);LinearLayout colors=row();EditText hex=new EditText(this);hex.setTextColor(ink);hex.setSingleLine(true);hex.setTextSize(15);hex.setText(String.format("#%06X",accent&0xffffff));for(int color:new int[]{0xff2266e5,0xff008577,0xff8b5cf6,0xffe05727,0xffd13b74}){View sw=new View(this);sw.setBackground(shape(color,20,color==accent?ink:0));LinearLayout.LayoutParams l=new LinearLayout.LayoutParams(dp(36),dp(36));l.rightMargin=dp(11);colors.addView(sw,l);sw.setContentDescription(String.format("Color #%06X",color&0xffffff));sw.setFocusable(true);sw.setOnClickListener(v->hex.setText(String.format("#%06X",color&0xffffff)));}add(box,colors,-1,-2,7);add(box,hex,-1,48,3);
        add(box,text("Offline map",16,ink,true),-1,-2,12);Switch offline=new Switch(this);offline.setText("Offline only (no map API requests)");offline.setTextColor(ink);offline.setChecked(offlineOnly);add(box,offline,-1,44,5);add(box,text(pack==null?"No region installed. Import a .offlinemap file built from an OSM data extract.":"Installed: "+pack.title,13,muted,false),-1,-2,5);
        add(box,button("Import offline map",false,()->{if(importing){toast("Map import already running.");return;}if(settingsDialog!=null)settingsDialog.dismiss();Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.setType("*/*");i.addCategory(Intent.CATEGORY_OPENABLE);startActivityForResult(i,IMPORT);}),-1,46,8);
        if(pack!=null){add(box,button("Explore installed map",false,()->{if(pack!=null)map.fitRegion(pack);}),-1,44,7);add(box,button("Remove installed map",false,()->new AlertDialog.Builder(this,dark?android.R.style.Theme_Material_Dialog_Alert:android.R.style.Theme_Material_Light_Dialog_Alert).setTitle("Remove offline map?").setMessage("The downloaded file on your phone is not affected.").setPositiveButton("Remove",(d,w)->removePack()).setNegativeButton("Cancel",null).show()),-1,44,7);}
        add(box,text("Optional online services",16,ink,true),-1,-2,13);
        add(box,text("Offline maps work without these settings. For online tiles, enter an HTTPS provider URL you are authorized to use. The public OpenStreetMap tile server is disabled after access was blocked.",12,muted,false),-1,-2,6);
        EditText t=field(box,"Authorized tile template (optional)",tileEndpoint),credit=field(box,"Tile provider attribution (if configured)",tileCredit),s=field(box,"Photon search endpoint",searchEndpoint),r=field(box,"Valhalla route endpoint",routeEndpoint);
        add(box,text("Public services are for occasional personal testing. Route times are estimates; transit schedules and live traffic are not included.",12,muted,false),-1,-2,8);
        add(box,button("Clear saved search history",false,()->{android.content.SharedPreferences.Editor ed=prefs.edit();for(String k:prefs.getAll().keySet())if(k.startsWith("search:"))ed.remove(k);ed.apply();toast("Saved searches cleared.");}),-1,42,8);add(box,button("Map data and attribution",false,()->open("https://www.openstreetmap.org/copyright")),-1,42,8);add(box,button("Report a map issue",false,()->open("https://www.openstreetmap.org/fixthemap")),-1,42,6);add(box,button("Setup guide / source code",false,()->open("https://github.com/chuajanice/OfflineMap")),-1,42,6);
        ScrollView scroll=new ScrollView(this);scroll.setBackgroundColor(card);scroll.addView(box);AlertDialog dialog=new AlertDialog.Builder(this,dark?android.R.style.Theme_Material_Dialog_Alert:android.R.style.Theme_Material_Light_Dialog_Alert).setTitle("Settings").setView(scroll).setNegativeButton("Cancel",null).setPositiveButton("Save",null).create();settingsDialog=dialog;dialog.setOnDismissListener(d->{if(settingsDialog==dialog)settingsDialog=null;});dialog.setOnShowListener(d->{dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{try{String h=hex.getText().toString().trim();if(!h.matches("#[0-9a-fA-F]{6}"))throw new IllegalArgumentException("Enter a color like #2266E5.");int color=Color.parseColor(h);String tu=t.getText().toString().trim(),su=s.getText().toString().trim(),ru=r.getText().toString().trim();String attribution=credit.getText().toString().trim();
                    if(!https(su)||!https(ru))throw new IllegalArgumentException("Online search and route endpoints must use HTTPS.");
                    if(!tu.isEmpty()&&(!https(tu)||!tu.contains("{z}")||!tu.contains("{x}")||!tu.contains("{y}")||attribution.isEmpty()))throw new IllegalArgumentException("Enter an authorized HTTPS tile template with {z}, {x}, {y} and provider attribution, or leave it blank.");
                    if(Services.blockedPublicTiles(tu))throw new IllegalArgumentException("The public OpenStreetMap tile server is disabled. Use the offline map or an authorized provider.");
                    tileCredit=attribution;accent=color;dark=theme.isChecked();offlineOnly=offline.isChecked();tileEndpoint=tu;searchEndpoint=su;routeEndpoint=ru;prefs.edit().putBoolean("dark",dark).putInt("accent",accent).putBoolean("offline",offlineOnly).putString("tile",tu).putString("tile_credit",tileCredit).putString("search",su).putString("route",ru).apply();map.tileAttribution(tileCredit);map.settings(tu,offlineOnly,connected);dialog.dismiss();buildUi();}catch(Exception e){toast(e.getMessage());}});});dialog.show();
    }
    void removePack(){
        if(pack==null){toast("No installed region.");return;}OfflinePack old=pack;pack=null;map.setPack(null);updateStatus();work.execute(()->{OfflinePack.file(this).delete();if(old!=null)try{old.close();}catch(Exception ignored){}main.post(()->toast("Offline region removed."));});
    }
    boolean https(String s){try{Uri u=Uri.parse(s);return "https".equals(u.getScheme())&&u.getHost()!=null;}catch(Exception e){return false;}}
    EditText field(LinearLayout p,String label,String value){add(p,text(label,12,muted,true),-1,-2,8);EditText e=new EditText(this);e.setTextColor(ink);e.setTextSize(12);e.setSingleLine(true);e.setText(value);e.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);add(p,e,-1,44,2);return e;}
    void open(String url){try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)));}catch(Exception e){toast("No browser available");}}
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);if(code!=IMPORT||result!=RESULT_OK||data==null||data.getData()==null||importing)return;
        Uri uri=data.getData();importing=true;updateStatus();
        ProgressDialog dialog=new ProgressDialog(this,dark?android.R.style.Theme_Material_Dialog_Alert:android.R.style.Theme_Material_Light_Dialog_Alert);
        dialog.setTitle("Preparing offline map");dialog.setMessage("Checking and installing the map. An older map may take extra time to convert. Keep the app open.");dialog.setIndeterminate(true);dialog.setCancelable(false);dialog.show();
        work.execute(()->{try{OfflinePack installed=OfflinePack.importFile(this,uri);
            main.post(()->{if(destroyed){installed.close();return;}dialog.dismiss();importing=false;OfflinePack old=pack;pack=installed;map.setPack(installed);
                offlineOnly=true;prefs.edit().putBoolean("offline",true).apply();map.settings(tileEndpoint,true,connected);
                if(latest!=null&&pack.contains(point(latest)))map.centerOnMe();else map.fitRegion(pack);
                updateStatus();toast("Installed "+pack.title+" • Offline only");if(old!=null)main.postDelayed(()->{try{old.close();}catch(Exception ignored){}},3000);
            });
        }catch(Exception e){main.post(()->{if(destroyed)return;dialog.dismiss();importing=false;updateStatus();alert("Import failed",(e.getMessage()==null?"Could not open this file.":e.getMessage())+"\n\nTry the Android-compatible map file or free up storage.");});}});
    }
    @Override protected void onDestroy(){destroyed=true;main.removeCallbacksAndMessages(null);map.shutdown();work.shutdownNow();searchWork.shutdownNow();if(pack!=null)pack.close();super.onDestroy();}
}
