package com.chuajanice.offlinemap;
public final class PortableBoundsTest {
    public static void main(String[] args){
        PortableBounds b=PortableBounds.parse("10.0,123.9;9.5,124.2;10.2,123.5");
        if(b.minLat!=9.5||b.maxLat!=10.2||b.minLon!=123.5||b.maxLon!=124.2)throw new AssertionError("Wrong bounds");
        b=PortableBounds.parse("10.0,123.9");
        if(b.minLat!=b.maxLat||b.minLon!=b.maxLon)throw new AssertionError("Point extent");
        for(String bad:new String[]{"","NaN,123","95,100","10,181","1","10,20;broken"}){
            try{PortableBounds.parse(bad);throw new AssertionError("Accepted "+bad);}catch(IllegalArgumentException expected){}
        }
        System.out.println("Portable bounds tests passed");
    }
}
