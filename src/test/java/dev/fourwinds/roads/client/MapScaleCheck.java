package dev.fourwinds.roads.client;

import java.util.ArrayList;
import java.util.List;

public final class MapScaleCheck {
    private MapScaleCheck() {}
    public static void check() {
        assert MapScale.border(960,2)==64;
        assert MapScale.border(480,16)==16;
        assert MapScale.border(240,1)==20;
        assert MapScale.covered(63,-19,64,20);
        assert MapScale.covered(-63,19,64,20);
        assert !MapScale.covered(63.5,0,64,20);
        assert !MapScale.covered(0,-20,64,20);
        assert !MapScale.covered(0,0,0,0);
        assert MapScale.block(-0.1,2,0)==-1;
        assert MapScale.block(-256,0.5,512)==0;
        assert MapScale.interval(0.5,75)==64;
        var labelled=new ArrayList<Long>();
        MapScale.ticks(-256,2,0,256,128,(pixel,block,major)->{
            assert block==2*pixel-256;
            if (major) labelled.add(block);
        });
        assert labelled.equals(List.of(-256L,-128L,0L,128L));
        MapScale.ticks(4.5,0.5,5,5,16,(p,b,m)->{ throw new AssertionError("empty ruler"); });
    }
}
