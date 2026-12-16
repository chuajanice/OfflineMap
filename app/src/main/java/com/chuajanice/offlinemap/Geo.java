package com.chuajanice.offlinemap;

import java.util.*;
import java.io.*;

final class Geo {
    static final double R = 6371000;
    static final class Point {
        final double lat, lon;
        Point(double lat,double lon){this.lat=lat; this.lon=lon;}
        boolean valid(){return Double.isFinite(lat)&&Double.isFinite(lon)&&Math.abs(lat)<=85.051129&&Math.abs(lon)<=180;}
    }
    static final class Place {
        final String name, address; final Point point;
        Place(String name,String address,Point point){this.name=name;this.address=address;this.point=point;}
    }
    static final class Route {
        final List<Point> points; final double meters, seconds; final String mode, source;
        Route(List<Point> points,double meters,double seconds,String mode,String source){this.points=points;this.meters=meters;this.seconds=seconds;this.mode=mode;this.source=source;}
    }
    static double clamp(double v,double lo,double hi){return Math.max(lo,Math.min(hi,v));}
    static double x(double lon){return (lon+180)/360;}
    static double y(double lat){double r=Math.toRadians(clamp(lat,-85.05112878,85.05112878));return (1-Math.log(Math.tan(r)+1/Math.cos(r))/Math.PI)/2;}
    static Point point(double x,double y){return new Point(Math.toDegrees(Math.atan(Math.sinh(Math.PI*(1-2*clamp(y,0,1))))),x*360-180);}
    static double distance(Point a,Point b){double dlat=Math.toRadians(b.lat-a.lat),dlon=Math.toRadians(b.lon-a.lon);double z=Math.sin(dlat/2)*Math.sin(dlat/2)+Math.cos(Math.toRadians(a.lat))*Math.cos(Math.toRadians(b.lat))*Math.sin(dlon/2)*Math.sin(dlon/2);return R*2*Math.asin(Math.sqrt(clamp(z,0,1)));}
    static List<Point> decode(String s){List<Point> out=new ArrayList<>();int[] i={0};long lat=0,lon=0;while(i[0]<s.length()){lat+=component(s,i);lon+=component(s,i);Point p=new Point(lat/1e6,lon/1e6);if(!p.valid())throw new IllegalArgumentException("Invalid route coordinate");out.add(p);}return out;}
    private static long component(String s,int[] pos){long result=0;int shift=0;while(pos[0]<s.length()&&shift<60){int b=s.charAt(pos[0]++)-63;if(b<0||b>63)throw new IllegalArgumentException("Invalid polyline");result|=(long)(b&31)<<shift;if((b&32)==0)return ((result&1)!=0)?~(result>>1):result>>1;shift+=5;}throw new IllegalArgumentException("Incomplete polyline");}
    static double segmentDistance(Point p,Point a,Point b){double k=Math.cos(Math.toRadians(p.lat));double ax=(a.lon-p.lon)*k,ay=a.lat-p.lat,bx=(b.lon-p.lon)*k,by=b.lat-p.lat,dx=bx-ax,dy=by-ay;double n=dx*dx+dy*dy,t=n==0?0:clamp(-(ax*dx+ay*dy)/n,0,1);return Math.hypot(ax+t*dx,ay+t*dy)*111195;}
    static double remaining(Route route,Point p){List<Point> pts=route.points;double best=Double.POSITIVE_INFINITY,remaining=route.meters,tail=0;for(int i=pts.size()-2;i>=0;i--){Point a=pts.get(i),b=pts.get(i+1);double d=segmentDistance(p,a,b);if(d<best){best=d;remaining=tail+Math.min(distance(p,b),distance(a,b));}tail+=distance(a,b);}return remaining;}
}
