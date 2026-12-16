package com.chuajanice.offlinemap;
import java.util.*;
public class GeoTest{
    static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
    static String encode(long n){long v=n<0?~(n<<1):n<<1;StringBuilder s=new StringBuilder();while(v>=32){s.append((char)(((v&31)|32)+63));v>>=5;}return s.append((char)(v+63)).toString();}
    public static void main(String[] args){
        Geo.Point a=new Geo.Point(10,120),b=new Geo.Point(10.001,120.001);
        Geo.Point inverse=Geo.point(Geo.x(a.lon),Geo.y(a.lat));
        check(Geo.distance(a,inverse)<.001,"Projection round trip");
        check(Geo.distance(a,b)>150&&Geo.distance(a,b)<160,"Distance");
        check(Geo.segmentDistance(new Geo.Point(10.0005,120.0005),a,b)<.1,"Point on segment");
        // Hand-encode the six-decimal values used by Valhalla.
        List<Geo.Point> decoded=Geo.decode(encode(10000000)+encode(120000000)+encode(1000)+encode(1000));
        check(decoded.size()==2&&Geo.distance(decoded.get(0),a)<.01&&Geo.distance(decoded.get(1),b)<.01,"Decode route shape");
        check(Geo.remaining(new Geo.Route(Arrays.asList(a,b),Geo.distance(a,b),90,"auto","test"),b)<.1,"Remaining at destination");
        boolean failed=false;try{Geo.decode("_");}catch(IllegalArgumentException e){failed=true;}check(failed,"Incomplete polyline must fail");
        System.out.println("Geo tests passed");
    }
}
