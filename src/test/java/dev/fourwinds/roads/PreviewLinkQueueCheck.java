package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

final class PreviewLinkQueueCheck {
    static void check() {
        overlappingTiles();
        nearestFirst();
        joinRunning();
        cancellationAndEviction();
        independentQuota();
        sharedHeading();
        helpingAndPriorities();
    }

    // One destination list for a crossroads. Two tiles need the same continuation,
    // a third lies on the opposite side and must not receive it.
    private static void sharedHeading() {
        var queue=new PreviewLinkQueue<String,Integer>(16);
        int[] made={0,0};
        var seen=new ArrayList<Integer>();
        for (int tile=-1;tile<=1;tile++) {
            int at=tile;
            queue.submit(tile,"direction",7,()->{ made[0]++; return 1; },()->true,toward->{
                if (at<0) { seen.add(-1); return; }
                queue.submit(at,"road",8,()->{ made[1]++; return 100+toward; },()->true,seen::add);
            });
        }
        assert queue.help(1,()->true)==1;
        assert seen.equals(List.of(-1)) && queue.queued()==1;
        queue.drain();
        assert made[0]==1 && made[1]==1;
        assert seen.equals(List.of(-1,101,101));
    }

    private static void independentQuota() {
        var queue=new PreviewLinkQueue<Integer,Integer>(3);
        var seen=new ArrayList<Integer>();
        for (int i=1;i<=3;i++) {
            int id=i;
            queue.submit(id,id,()->id,()->true,seen::add);
        }
        // An owner can leave after a slice, a helper can take one, then a slower mode drains.
        assert queue.help(1,()->true)==1;
        assert queue.help(1,()->true)==1;
        queue.drain();
        queue.submit(1,1,()->{ throw new AssertionError("helper evicted a live result"); },()->true,seen::add);
        queue.submit(4,4,()->4,()->true,seen::add);
        queue.drain();
        queue.submit(2,2,()->22,()->true,seen::add);
        queue.drain();
        assert seen.equals(List.of(1,2,3,1,4,22));
    }

    private static void helpingAndPriorities() {
        var queue=new PreviewLinkQueue<Integer,Integer>(8);
        var received=new ArrayList<Integer>();
        queue.submit(11L,1,1,()->1,()->true,received::add);
        queue.submit(12L,2,99,()->2,()->true,received::add);
        queue.submit(13L,3,8,()->3,()->true,received::add);
        queue.prefer(java.util.Set.of(12L));
        assert queue.queued()==3;
        assert queue.help(1,()->false)==0;
        assert queue.help(1,()->true)==1;
        assert received.equals(List.of(2)) && queue.queued()==2;
        queue.submit(12L,3,9,()->{ throw new AssertionError("duplicate promoted link"); },()->true,received::add);
        assert queue.help(4,()->received.size()==1)==1;
        assert received.equals(List.of(2,3,3));
        queue.prefer(java.util.Set.of());
        queue.drain();
        assert queue.queued()==0 && received.equals(List.of(2,3,3,1));
        assert PreviewTerrain.helpers(2,7,10,false)==0;
        assert PreviewTerrain.helpers(3,7,10,true)==6;
        assert PreviewTerrain.helpers(4,7,10,true)==7;
        assert PreviewTerrain.helpers(4,7,2,false)==2;
        assert PreviewTerrain.helpers(3,1,1,true)==0;
    }

    private static void nearestFirst() {
        var queue=new PreviewLinkQueue<Integer,Integer>(4);
        var received=new ArrayList<Integer>();
        queue.submit(1,300,()->1,()->true,received::add);
        queue.submit(2,20,()->2,()->true,received::add);
        queue.submit(3,20,()->3,()->true,received::add);
        queue.drain();
        assert received.equals(List.of(2,3,1));
    }

    // Each tile has its own near test. The same raw route can belong to several tiles or none.
    private static void overlappingTiles() {
        var queue=new PreviewLinkQueue<Integer,List<Integer>>(64);
        int[] calls={0};
        var expected=new ArrayList<List<Integer>>();
        var actual=new ArrayList<List<Integer>>();
        for (int tile=-4;tile<=4;tile++) {
            int centre=tile*256;
            var reference=new ArrayList<Integer>();
            var received=new ArrayList<Integer>();
            for (int link=tile-3;link<=tile+3;link++) {
                int key=link;
                var legs=List.of(key*256-100,key*256+170);
                for (int x:legs) if (Math.abs(centre-x)<=160) reference.add(x);
                queue.submit(key,0,()->{ calls[0]++; return legs; },()->true,routes->{
                    for (int x:routes) if (Math.abs(centre-x)<=160) received.add(x);
                });
            }
            expected.add(reference);
            actual.add(received);
        }
        queue.drain();
        assert expected.equals(actual);
        assert calls[0]==15 : "63 requests should plan 15 distinct links";
        queue.submit(0,0,()->{ throw new AssertionError("missed completed link"); },()->true,legs->{
            assert legs.equals(List.of(-100,170));
        });
        queue.drain();
    }

    // One worker owns a slow route. The second can still plan another link and return immediately.
    private static void joinRunning() {
        var queue=new PreviewLinkQueue<Integer,Integer>(2);
        var started=new CompletableFuture<Void>();
        var release=new CompletableFuture<Void>();
        var count=new AtomicInteger();
        var workers=Executors.newFixedThreadPool(2);
        try {
            queue.submit(1,0,()->{
                started.complete(null);
                release.join();
                return 10;
            },()->true,count::addAndGet);
            var owner=workers.submit(queue::drain);
            started.get(10,TimeUnit.SECONDS);
            queue.submit(1,0,()->{ throw new AssertionError("duplicate running link"); },()->true,count::addAndGet);
            queue.submit(2,0,()->3,()->true,count::addAndGet);
            workers.submit(queue::drain).get(10,TimeUnit.SECONDS);
            assert count.get()==3;
            release.complete(null);
            owner.get(10,TimeUnit.SECONDS);
            assert count.get()==23;
        } catch (Exception e) {
            throw new AssertionError(e);
        } finally {
            release.complete(null);
            workers.shutdownNow();
        }
    }

    private static void cancellationAndEviction() {
        var queue=new PreviewLinkQueue<Integer,Integer>(1);
        var received=new ArrayList<Integer>();
        boolean[] live={true};
        queue.submit(1,0,()->{ throw new AssertionError("stale work"); },()->live[0],received::add);
        queue.submit(2,0,()->20,()->live[0],received::add);
        queue.submit(2,0,()->20,()->true,received::add);
        live[0]=false;
        queue.drain();
        assert received.size()==3 && received.get(0)==null && received.get(1)==null && received.get(2)==20;
        received.clear();
        queue.submit(1,0,()->10,()->true,received::add);
        queue.drain();
        queue.submit(2,0,()->21,()->true,received::add);
        queue.drain();
        assert received.equals(List.of(10,21));
    }
}
