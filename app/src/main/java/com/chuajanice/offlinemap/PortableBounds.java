package com.chuajanice.offlinemap;

/** Geometry extent parsed without any SQLite extension. */
final class PortableBounds {
    final double minLat,maxLat,minLon,maxLon;
    PortableBounds(double a,double b,double c,double d){minLat=a;maxLat=b;minLon=c;maxLon=d;}
    static PortableBounds parse(String geometry){
        if(geometry==null||geometry.isEmpty()||geometry.length()>500000)throw new IllegalArgumentException("Invalid map geometry");
        double a=90,b=-90,c=180,d=-180;
        int pos=0,points=0;
        while(pos<geometry.length()){
            int end=geometry.indexOf(';',pos);if(end<0)end=geometry.length();
            int split=geometry.indexOf(',',pos);if(split<pos||split>=end)throw new IllegalArgumentException("Invalid map coordinate");
            double lat=Double.parseDouble(geometry.substring(pos,split)),lon=Double.parseDouble(geometry.substring(split+1,end));
            if(!new Geo.Point(lat,lon).valid())throw new IllegalArgumentException("Invalid map coordinate");
            a=Math.min(a,lat);b=Math.max(b,lat);c=Math.min(c,lon);d=Math.max(d,lon);
            pos=end+1;points++;
        }
        if(points==0)throw new IllegalArgumentException("Empty geometry");
        return new PortableBounds(a,b,c,d);
    }
}
