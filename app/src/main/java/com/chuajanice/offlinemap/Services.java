package com.chuajanice.offlinemap;

import android.content.*;
import android.net.*;
import android.net.http.HttpResponseCache;
import android.graphics.*;
import java.net.*;
import java.io.*;
import java.util.*;
import org.json.*;

final class Services {
    static final String TILE=""; // raster providers must be explicitly configured
    static final String SEARCH="https://photon.komoot.io/api/";
    static final String ROUTE="https://valhalla1.openstreetmap.de/route";
    static final String AGENT="OfflineMap/0.1.1 (Android; https://github.com/chuajanice/OfflineMap)";
    private static long lastSearch;
    static boolean online(Context c){ConnectivityManager cm=(ConnectivityManager)c.getSystemService(Context.CONNECTIVITY_SERVICE);Network n=cm.getActiveNetwork();NetworkCapabilities caps=n==null?null:cm.getNetworkCapabilities(n);return caps!=null&&caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)&&caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);}
    static void installCache(Context c){try{if(HttpResponseCache.getInstalled()==null)HttpResponseCache.install(new File(c.getCacheDir(),"http-v2"),100L*1024*1024);}catch(IOException ignored){}}
    static boolean blockedPublicTiles(String url){
        String host=android.net.Uri.parse(url).getHost();
        if(host==null)return false;host=host.toLowerCase(Locale.ROOT);
        return host.equals("tile.openstreetmap.org")||host.endsWith(".tile.openstreetmap.org");
    }
    static HttpURLConnection connection(String url)throws IOException{
        URL u=new URL(url);if(!u.getProtocol().equals("https"))throw new IOException("Use an HTTPS provider URL.");
        HttpURLConnection c=(HttpURLConnection)u.openConnection();c.setConnectTimeout(12000);c.setReadTimeout(18000);c.setRequestProperty("User-Agent",AGENT);c.setRequestProperty("X-Client-Id","chuajanice-OfflineMap");c.setInstanceFollowRedirects(false);return c;
    }
    static String read(HttpURLConnection c)throws IOException{
        try{int code=c.getResponseCode();if(code!=200)throw new IOException("Provider returned HTTP "+code+". Try again later or use an offline pack.");try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1){if(out.size()+n>12*1024*1024)throw new IOException("Provider response is too large.");out.write(b,0,n);}return out.toString("UTF-8");}}finally{c.disconnect();}
    }
    static List<Geo.Place> search(String endpoint,String query,Geo.Point around)throws Exception{
        synchronized(Services.class){long wait=1200-(System.currentTimeMillis()-lastSearch);if(wait>0)Thread.sleep(wait);lastSearch=System.currentTimeMillis();}
        String url=endpoint+(endpoint.contains("?")?"&":"?")+"q="+URLEncoder.encode(query,"UTF-8")+"&limit=8";
        if(around!=null)url+="&lat="+around.lat+"&lon="+around.lon;
        JSONArray features=new JSONObject(read(connection(url))).getJSONArray("features"); List<Geo.Place> out=new ArrayList<>();
        for(int i=0;i<features.length();i++){JSONObject f=features.getJSONObject(i),p=f.getJSONObject("properties");JSONArray coords=f.getJSONObject("geometry").getJSONArray("coordinates");Geo.Point point=new Geo.Point(coords.getDouble(1),coords.getDouble(0));if(!point.valid())continue;LinkedHashSet<String> address=new LinkedHashSet<>();String name=p.optString("name",p.optString("street","Destination"));for(String k:new String[]{"housenumber","street","district","locality","city","county","state","country"}){String v=p.optString(k,"");if(!v.isEmpty()&&!v.equals(name))address.add(v);}out.add(new Geo.Place(name,String.join(", ",address),point));}return out;
    }
    static List<Geo.Route> route(String endpoint,Geo.Point from,Geo.Point to,String mode)throws Exception{
        JSONObject req=new JSONObject();JSONArray locs=new JSONArray();for(Geo.Point p:new Geo.Point[]{from,to})locs.put(new JSONObject().put("lat",p.lat).put("lon",p.lon));req.put("locations",locs).put("costing",mode).put("alternates",2).put("units","kilometers");
        HttpURLConnection c=connection(endpoint);c.setRequestMethod("POST");c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json");byte[] body=req.toString().getBytes("UTF-8");c.setFixedLengthStreamingMode(body.length);try(OutputStream out=c.getOutputStream()){out.write(body);}
        JSONObject result=new JSONObject(read(c));List<Geo.Route> routes=new ArrayList<>();routes.add(parseTrip(result.getJSONObject("trip"),mode));JSONArray alts=result.optJSONArray("alternates");if(alts!=null)for(int i=0;i<alts.length()&&routes.size()<3;i++){JSONObject trip=alts.getJSONObject(i).optJSONObject("trip");if(trip!=null)try{routes.add(parseTrip(trip,mode));}catch(Exception ignored){}}
        routes.sort(Comparator.comparingDouble(r->r.seconds));return routes;
    }
    static Geo.Route parseTrip(JSONObject trip,String mode)throws JSONException{
        JSONObject summary=trip.getJSONObject("summary");JSONArray legs=trip.getJSONArray("legs");List<Geo.Point> points=new ArrayList<>();for(int i=0;i<legs.length();i++)points.addAll(Geo.decode(legs.getJSONObject(i).getString("shape")));if(points.size()<2)throw new JSONException("Empty route");double m=summary.getDouble("length")*1000,s=summary.getDouble("time");if(!Double.isFinite(m)||!Double.isFinite(s)||m<0||s<0)throw new JSONException("Invalid route summary");return new Geo.Route(points,m,s,mode,"Online • Valhalla");
    }
    static String saveRoutes(List<Geo.Route> routes,Geo.Place dest)throws JSONException{
        JSONObject obj=new JSONObject().put("name",dest.name).put("address",dest.address).put("lat",dest.point.lat).put("lon",dest.point.lon);JSONArray arr=new JSONArray();for(Geo.Route r:routes){JSONArray pts=new JSONArray();for(Geo.Point p:r.points)pts.put(new JSONArray().put(p.lat).put(p.lon));arr.put(new JSONObject().put("points",pts).put("meters",r.meters).put("seconds",r.seconds).put("mode",r.mode).put("source",r.source));}return obj.put("routes",arr).toString();
    }
    static List<Geo.Route> loadRoutes(JSONObject obj)throws JSONException{
        List<Geo.Route> out=new ArrayList<>();JSONArray arr=obj.getJSONArray("routes");for(int i=0;i<arr.length();i++){JSONObject r=arr.getJSONObject(i);JSONArray a=r.getJSONArray("points");List<Geo.Point> p=new ArrayList<>();for(int j=0;j<a.length();j++){JSONArray xy=a.getJSONArray(j);Geo.Point n=new Geo.Point(xy.getDouble(0),xy.getDouble(1));if(!n.valid())throw new JSONException("Invalid saved point");p.add(n);}out.add(new Geo.Route(p,r.getDouble("meters"),r.getDouble("seconds"),r.getString("mode"),"Saved route • estimated"));}return out;
    }
}
