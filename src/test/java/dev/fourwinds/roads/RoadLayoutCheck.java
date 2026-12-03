package dev.fourwinds.roads;

import static dev.fourwinds.roads.RoadLayout.*;

public class RoadLayoutCheck {
    // Somebody walks through a waypost's plaque: it gives way, swings back past the middle and comes to rest.
    private static void checkWaypostSway() {
        var sway=dev.fourwinds.roads.client.WaypostSway.village();
        double z=-0.8,most=0,least=0;
        boolean knocked=false;
        for (int tick=0;tick<600;tick++) {
            var heads=new java.util.ArrayList<dev.fourwinds.roads.client.WaypostSway.Head>();
            if (tick<14) heads.add(new dev.fourwinds.roads.client.WaypostSway.Head(1.28,0.55,z,1.28,0.55,z+=0.216,0.25));
            knocked|=sway.tick(heads)>1;
            most=Math.max(most,sway.swing(1));
            least=Math.min(least,sway.swing(1));
        }
        assert knocked && most>0.8 && least<-0.4 && sway.still():most+" "+least;
    }

    public static void main(String[] args) {
        checkTerrainRoutes();
        checkCountryTracks();
        checkDiagonalTracks();
        checkRoutePlanner();
        checkGroundFollowing();
        checkFinishFade();
        checkFloodplainRoute();
        checkWaysideStops();
        checkVillageBypass();
        checkHillsideJunction();
        checkWaypostSway();
        int lastBank=70;
        for (int d=1;d<=6;d++) {
            int bank=bankHeight(d,75,70,true);
            assert bank>=lastBank && bank<=lastBank+1 && bank<=75;
            assert bankHeight(d,75,70,false)==75;
            assert bankHeight(d,70,70,true)==70;
            for (int fill=1;fill<=4;fill++) assert bankHeight(d,70,70+fill,true)==70+Math.max(0,fill-d);
            assert bankHeight(d,70,75,true)==70;
            assert bankHeight(d,70,74,false)==70;
            lastBank=bank;
        }
        checkPiers();
        checkBridgeBays();
        checkBridgeSeats();
        for (int width:new int[]{3,4,5}) {
            for (boolean between:new boolean[]{false,true}) {
                int left=edge(width,-1),right=edge(width,1);
                assert right+2-(left-2)+1==width+4;
                assert vaultClearance(0,between)>=7 && vaultClearance(1,between)>=8;
                for (int off=left-2;off<=right+2;off++) {
                    int h=vaultClearance(depth(width,off),between);
                    assert h==vaultClearance(depth(width,left+right-off),between) && h>=5;
                    assert Math.abs(h-vaultClearance(depth(width,off+1),between))<=1;
                }
            }
        }
        for (int start=-20;start<21;start++) for (int length=0;length<12;length++) {
            int from=start,until=start+length;
            for (int i=from-1;i<=until;i++)
                assert sustainedCover(i,t->t>=from && t<until)==(i>=from && i<until && length>=4);
        }
        for (long seed : new long[]{-91, 0, 97, Long.MAX_VALUE}) {
            for (int i = -5; i <= 5; i++) {
                for (boolean eastWest : new boolean[]{true, false}) {
                    Road road = new Road(seed, eastWest, i);
                    for (int group=-64;group<=64;group++) {
                        int t=stopStation(road,group),phase=Math.floorMod(t,SPACING);
                        assert Math.floorDiv(t,2*SPACING)==group && Math.min(phase,SPACING-phase)>=55;
                        assert Math.floorMod(t,16)==7 && t-stopStation(road,group-1)>=112;
                    }
                    assert road.width() == (Math.floorMod(i,3) == 0 ? 5 : 4);
                    assert edge(road.width(),1) - edge(road.width(),-1) + 1 == road.width();
                    for (int start=-SPACING*2; start<=SPACING; start+=SPACING) {
                        int bend=0;
                        for (int t=start; t<start+SPACING; t++) bend=Math.max(bend,Math.abs(road.center(t)-i*SPACING));
                        assert bend >= 16 && bend <= MAX_BEND;
                    }
                    for (int t = -600; t <= 600; t++) {
                        assert Math.abs(road.center(t) - road.center(t - 1)) <= 1;
                        if (t % SPACING == 0) assert road.center(t) == i * SPACING;
                        Point door = road.point(t, Math.floorMod(t, 161) - 80);
                        Spur spur = toRoad(seed, door, !eastWest, door, false);
                        assert spur.width() == 3;
                        assert Math.abs(wear(seed,road,t)-wear(seed,road,t-1))<=3;
                        assert Math.abs(wear(seed,spur,t)-wear(seed,spur,t-1))<=5;
                        assert spur.point(spur.end(), 0).equals(door);
                        assert spur.sign().distanceTo(spur.point(spur.signTurn(),2))==1;
                        assert spur.point(spur.signTurn(),2).distanceTo(spur.point(spur.signTurn(),edge(spur.width(),1)))==1;
                        Point turn = spur.point(spur.turn(), 0);
                        assert nearest(seed, eastWest, turn).center(turn.along(eastWest)) == turn.across(eastWest);
                        assert turn.distanceTo(door) <= 101;
                        assert spur.contains(spur.turn()) && spur.contains(spur.end());
                        for (int s = Math.min(spur.turn(), spur.end()); s < Math.max(spur.turn(), spur.end()); s++) {
                            assert Math.abs(spur.center(s) - spur.center(s + 1)) <= 1;
                        }
                    }
                }
            }
        }
    }
    // A planned route keeps out of a river that runs beside it, crosses one that lies across it on a short,
    // straight line, and goes round a hill rather than over it.
    private static void checkRoutePlanner() {
        class Ground implements RoutePlanner.Ground {
            final java.util.function.BiPredicate<Integer,Integer> water;
            final java.util.function.IntBinaryOperator hill;
            Ground(java.util.function.BiPredicate<Integer,Integer> water,java.util.function.IntBinaryOperator hill) { this.water=water; this.hill=hill; }
            public int height(int x,int z) { return wet(x,z)?62:hill.applyAsInt(x,z); }
            public boolean wet(int x,int z) { return water.test(x,z); }
            public boolean sea(int x,int z) { return false; }
        }
        var flat=(java.util.function.IntBinaryOperator)(x,z)->70;
        // A river beside the direct line is never followed.
        var along=new Ground((x,z)->x>=-10 && x<=30 && z>=200 && z<=400,flat);
        var line=walk(RoutePlanner.plan(new Point(5,0),new Point(10,600),4,12345L,70,70,along),new Point(5,0),new Point(10,600));
        for (Point p:line) assert !along.wet(p.x(),p.z()) : "along "+p;
        // A river across the way is crossed once, short and straight.
        var across=new Ground((x,z)->z>=300 && z<=340,flat);
        line=walk(RoutePlanner.plan(new Point(0,0),new Point(60,640),4,777L,70,70,across),new Point(0,0),new Point(60,640));
        int wet=0,firstWet=-1,lastWet=-1;
        for (int i=0;i<line.size();i++) if (across.wet(line.get(i).x(),line.get(i).z())) { wet++; if (firstWet<0) firstWet=i; lastWet=i; }
        assert wet>0 && wet<=45 && lastWet-firstWet+1==wet : "crossing "+wet+" over "+(lastWet-firstWet+1);
        int dx=Integer.signum(line.get(lastWet).x()-line.get(firstWet).x());
        for (int i=firstWet+1;i<=lastWet;i++) {
            int step=line.get(i).x()-line.get(i-1).x();
            assert step==0 || step==dx : "deck bends at "+line.get(i);
        }
        // A lake on the direct line is skirted on dry land.
        var lake=new Ground((x,z)->Math.hypot(x,z-400)<=110,flat);
        line=walk(RoutePlanner.plan(new Point(0,0),new Point(0,800),4,31L,70,70,lake),new Point(0,0),new Point(0,800));
        for (Point p:line) assert !lake.wet(p.x(),p.z()) : "through the lake at "+p;
        // A round hill is skirted rather than climbed.
        var hill=new Ground((x,z)->false,(x,z)->Math.max(70,130-(int)Math.hypot(x,z-300)));
        line=walk(RoutePlanner.plan(new Point(0,0),new Point(0,600),4,99L,70,70,hill),new Point(0,0),new Point(0,600));
        int highest=0;
        for (Point p:line) highest=Math.max(highest,hill.height(p.x(),p.z()));
        assert highest<=86 : "climbed to "+highest;
        // A ridge across the whole way is crossed at its saddle.
        var ridge=new Ground((x,z)->false,(x,z)->70+Math.max(0,40-Math.abs(z-300))*Math.min(60,Math.abs(x-200))/60);
        line=walk(RoutePlanner.plan(new Point(0,0),new Point(0,600),4,5L,70,70,ridge),new Point(0,0),new Point(0,600));
        highest=0;
        for (Point p:line) highest=Math.max(highest,ridge.height(p.x(),p.z()));
        assert highest<=90 : "crossed the ridge at "+highest;
        // Nothing sensible crosses a wall of cliffs.
        var cliff=new Ground((x,z)->false,(x,z)->z>=300?160:70);
        assert RoutePlanner.plan(new Point(0,0),new Point(0,600),4,5L,70,160,cliff)==null;
    }

    // The legs of a planned route, joined into one line of blocks from a to b. Every leg runs along its axis without
    // turning back, steps at most one block across per block, and starts where the last one ended.
    private static java.util.List<Point> walk(java.util.List<RoutePlanner.Plan> legs,Point a,Point b) {
        assert legs!=null && !legs.isEmpty() : "no route";
        var line=new java.util.ArrayList<Point>();
        for (var leg:legs) {
            assert leg.stations().length>=2 && leg.stations()[0]==leg.start() && leg.stations()[leg.stations().length-1]==leg.end();
            for (int t=leg.start()+1;t<=leg.end();t++) assert Math.abs(leg.centers()[t-leg.start()]-leg.centers()[t-1-leg.start()])<=1;
            var part=new java.util.ArrayList<Point>();
            for (int t=leg.start();t<=leg.end();t++) {
                int c=leg.centers()[t-leg.start()];
                part.add(leg.eastWest()?new Point(t,c):new Point(c,t));
            }
            if (leg.reversed()) java.util.Collections.reverse(part);
            if (!line.isEmpty()) {
                assert line.get(line.size()-1).equals(part.get(0)) : "legs part at "+part.get(0);
                part.remove(0);
            }
            line.addAll(part);
        }
        assert line.get(0).equals(a) && line.get(line.size()-1).equals(b) : line.get(0)+" "+line.get(line.size()-1);
        return line;
    }

    private static void checkCountryTracks() {
        var tufts=java.util.EnumSet.noneOf(Tread.class);
        for (boolean ew:new boolean[]{false,true}) {
            Road lane=new Road(117,ew,-2);
            Spur spur=new Spur(ew,-80,60,11,-7,new Point(60,11),false);
            for (Path path:new Path[]{lane,spur}) {
                var seen=java.util.EnumSet.noneOf(Tread.class);
                int[] previous=null;
                int[] run=new int[5];
                Tread[] last=new Tread[5];
                boolean anyRutted=false,anyOpen=false;
                for (int t=-80;t<=60;t++) {
                    boolean rutted=rutted(117,path,t) && straight(path,t);
                    if (rutted) anyRutted=true; else anyOpen=true;
                    int first=rut(117,path,t);
                    int[] ruts={path.center(t)+first,path.center(t)+first+2};
                    int walking=0;
                    int left=edge(path.width(),-1),right=edge(path.width(),1);
                    Tread[] row=new Tread[right-left+1];
                    for (int off=left;off<=right;off++) row[off-left]=track(117,path,t,off);
                    for (int off=left;off<=right;off++) {
                        Tread tread=row[off-left];
                        seen.add(tread);
                        if (tread!=Tread.TURF) walking++;
                        // Off the ruts, no contrasting material runs along the lane as a stripe one block wide.
                        int column=off+2;
                        boolean wheel=rutted && off>=first && off<=first+2;
                        // Turf along the outer column is the verge narrowing the lane, not a stripe on it.
                        boolean verge=tread==Tread.TURF && (off==left || off==right);
                        boolean alone=tread!=Tread.EARTH && !verge && (off==left || row[off-left-1]!=tread) && (off==right || row[off-left+1]!=tread);
                        run[column]=!wheel && alone && tread==last[column]?run[column]+1:1;
                        last[column]=wheel || !alone?null:tread;
                        if (!wheel && alone) assert run[column]<=8 : path+" "+t+" "+off+" "+tread;
                    }
                    assert walking>=2;
                    // A wheel line can drift sideways, but only one block between rows.
                    if (rutted && previous!=null) for (int r:ruts) assert Math.abs(r-previous[0])<=1 || Math.abs(r-previous[1])<=1;
                    previous=rutted?ruts:null;
                }
                // Over a longer run a lane passes both rutted and open stretches.
                for (int t=-600;t<=600 && path.width()>3;t++) if (rutted(117,path,t)) anyRutted=true; else anyOpen=true;
                assert path.width()==3 || anyRutted && anyOpen;
                assert seen.containsAll(java.util.EnumSet.of(Tread.PATH,Tread.EARTH,Tread.GRAVEL));
                tufts.addAll(seen);
            }
        }
        assert tufts.contains(Tread.TURF);
        assert groundedKnot(78,78,78,70)==71;
        assert groundedKnot(78,84,78,55)==76;
        assert groundedKnot(78,68,78,81)==78;
        for (int t=1;t<48;t++) {
            int y=BridgeAlignment.approachGrade(64,t,70,48,null);
            assert y==(t<13?70-(t-1)/2:64);
        }
        assert BridgeAlignment.approachGrade(63,7,68,7,76)==72;
    }

    // A lane that steps sideways every row must not turn its cross-section into a chequerboard.
    private static void checkDiagonalTracks() {
        for (int width:new int[]{3,4,5}) {
            Path diagonal=new Path() {
                public boolean eastWest() { return true; }
                public int center(int along) { return along; }
                public int width() { return width; }
                public int route() { return 41+width; }
            };
            java.util.Map<Point,Tread> ground=new java.util.HashMap<>();
            for (int t=-400;t<=400;t++)
                for (int off=edge(width,-1);off<=edge(width,1);off++) ground.put(diagonal.point(t,off),track(117,diagonal,t,off));
            int windows=0,chequers=0;
            for (var entry:ground.entrySet()) {
                Point p=entry.getKey();
                Tread a=entry.getValue(),b=ground.get(new Point(p.x()+1,p.z()));
                Tread c=ground.get(new Point(p.x(),p.z()+1)),d=ground.get(new Point(p.x()+1,p.z()+1));
                if (b==null || c==null || d==null) continue;
                windows++;
                if (a==d && b==c && a!=b) chequers++;
            }
            // Patches can meet corner to corner now and then. A repeating cross-section does so everywhere.
            assert chequers*12<windows : "chequered "+chequers+" of "+windows;
            for (int t=-400;t<=400;t++) assert !straight(diagonal,t);
        }
    }

    // The grade dips into a hollow and over a knoll by about half their depth, follows a broad valley, and
    // never departs from the planned line faster than the planner allows.
    private static void checkGroundFollowing() {
        java.util.function.IntUnaryOperator flat=t->0;
        assert RoutePlanner.follow(flat,0)==0;
        assert RoutePlanner.follow(t->RoutePlanner.UNKNOWN,0)==0;
        java.util.function.IntUnaryOperator pit=t->t>=0 && t<6?-12:0;
        java.util.function.IntUnaryOperator valley=t->Math.abs(t)<=60?-8:0;
        java.util.function.IntUnaryOperator knoll=t->t>=0 && t<4?9:0;
        java.util.function.IntUnaryOperator river=t->t>=-10 && t<10?RoutePlanner.UNKNOWN:t<0?-2:3;
        for (var ground:java.util.List.of(pit,valley,knoll,river)) {
            for (int t=-200;t<200;t++) {
                double step=Math.abs(RoutePlanner.follow(ground,t+1)-RoutePlanner.follow(ground,t));
                assert step<=RoutePlanner.FOLLOW_RISE/(double)RoutePlanner.FOLLOW_RUN+1e-9 : "grade departs by "+step+" at "+t;
            }
        }
        double fill=RoutePlanner.follow(pit,3)-pit.applyAsInt(3);
        assert fill>=4 && fill<=8 : "pit fill "+fill;
        assert RoutePlanner.follow(valley,0)==-8;
        double cut=knoll.applyAsInt(2)-RoutePlanner.follow(knoll,2);
        assert cut>=3 && cut<=7 : "knoll cut "+cut;
        assert Math.abs(RoutePlanner.follow(river,-30)+2)<1e-9 && Math.abs(RoutePlanner.follow(river,30)-3)<1e-9;
    }

    private static void checkFinishFade() {
        // A tile takes one of the two grades nearest its finish, and the finish falls one point per block.
        // Neighbouring rows can therefore never differ by more than one grade, whatever the noise.
        for (int q=TRODDEN*FADE;q<=DRESSED_STONE*FADE;q++) {
            for (int a=0;a<100;a+=3) {
                int level=finishLevel(q,a);
                assert level>=TRODDEN && level<=DRESSED_STONE && level>=q/FADE && level<=q/FADE+1;
                assert a==0 || level>=finishLevel(q,a-3);
                for (int b=0;b<100;b+=3) if (q>TRODDEN*FADE) assert Math.abs(level-finishLevel(q-1,b))<=1;
            }
        }
        assert finishLevel(DRESSED_STONE*FADE,0)==DRESSED_STONE && finishLevel(TRODDEN*FADE,99)==TRODDEN;
        // A stone deck at the end of a lane: dressed stone, setts, gravel and then the worn lane, each over several rows.
        for (int d=0;d+FADE<=3*FADE;d++) {
            int here=finishLevel(DRESSED_STONE*FADE-d,50),later=finishLevel(DRESSED_STONE*FADE-d-FADE,50);
            assert here-later==1 : "row "+d;
        }
        assert finishLevel(DRESSED_STONE*FADE-3*FADE+1,99)==TRODDEN+1 && finishLevel(DRESSED_STONE*FADE-3*FADE,99)==TRODDEN;
        for (int wear=0;wear<100;wear++) {
            int q=highwayFinish(wear);
            assert q>=GRAVELLED*FADE && q<=PAVED*FADE && (wear==0 || q<=highwayFinish(wear-1));
        }
        for (int width:new int[]{3,4,5}) {
            int last=5;
            for (int d=0;d<=3*WIDTH_TAPER;d++) {
                int w=taperedWidth(width,d);
                assert w>=width && w<=last && last-w<=1 && (d%WIDTH_TAPER!=0 || d==0 || w>=width);
                last=w;
            }
            assert taperedWidth(width,0)==5 && taperedWidth(width,(5-width)*WIDTH_TAPER)==width;
        }
    }

    private static void checkFloodplainRoute() {
        for (boolean ew:new boolean[]{true,false}) {
            Road road=new Road(21,ew,1);
            java.util.function.IntBinaryOperator pool=(x,z)->{
                int t=ew?x:z,c=ew?z:x;
                return t>=36 && t<=132 && Math.abs(c-road.seedCenter(t))<=8?1:0;
            };
            var first=new RoadSection.Junction(road.point(0,0),64);
            var last=new RoadSection.Junction(road.point(SPACING,0),64);
            var section=new RoadSection(road,first,last,62,(x,z)->64,java.util.List.of(),pool);
            int wet=0;
            for (int t=0;t<=SPACING;t++) {
                int c=section.center(road,t);
                wet+=pool.applyAsInt(ew?t:c,ew?c:t);
                if (t>0) assert Math.abs(c-section.center(road,t-1))<=1;
            }
            assert wet<10 : "lane stayed in the flooded channel for "+wet+" rows";
        }
    }

    private static void checkWaysideStops() {
        for (boolean shelter:new boolean[]{true,false}) {
            var blocks=new java.util.HashMap<String,WaysidePlan.Piece>();
            WaysidePlan.draw(shelter,(u,v,h,p)->{
                assert Math.abs(u)<=WaysidePlan.half(shelter) && v>=0 && v<=WaysidePlan.back(shelter);
                assert h>0 && h<=WaysidePlan.headroom(shelter,v);
                assert blocks.put(u+","+v+","+h,p)==null;
            });
            if (shelter) {
                assert blocks.get("0,1,3")==WaysidePlan.Piece.ROOF_IN && blocks.get("0,5,3")==WaysidePlan.Piece.ROOF_OUT;
                assert blocks.get("0,3,5")==WaysidePlan.Piece.RIDGE && blocks.get("0,4,1")==WaysidePlan.Piece.SEAT;
                assert !blocks.containsKey("0,2,2") && !blocks.containsKey("0,1,1");
                assert blocks.get("-2,2,1")==WaysidePlan.Piece.BASE && blocks.get("-2,2,2")==WaysidePlan.Piece.POST;
            } else {
                assert blocks.size()==4 && blocks.get("-1,1,1")==WaysidePlan.Piece.LOW_STEP;
                assert blocks.get("0,1,1")==WaysidePlan.Piece.STEP && blocks.get("1,1,2")==WaysidePlan.Piece.LOW_STEP;
            }
        }
    }

    private static void checkBridgeSeats() {
        var bank=new BridgeAlignment(0,14,new BridgeAlignment.Line(0,0,0));
        assert bank.timberBanks(4,65,(t,c)->128)==null;
        assert new BridgeBay(1,7).equals(bank.timberBanks(4,65,(t,c)->t>=2 && t<=6 && c==1?125:130));
        assert new BridgeBay(1,10).equals(bank.timberBanks(4,65,(t,c)->t==2?125:t==9?120:130));
        Road diagonal=new Road(42,true,0,t->Math.floorDiv(t+1,2));
        var skewed=BridgeAlignment.fit(diagonal,-5,5,83,36,-48,48,(t,c)->{
            if (Math.abs(c-diagonal.center(t))>3) return 108*2;
            return Math.abs(t)<=4?62*2+1:Math.min(84,62+2*(Math.abs(t)-4))*2;
        });
        assert skewed!=null && skewed.center(skewed.left())<skewed.center(skewed.right());
        // A high, dry gravel bar in the middle of an otherwise wet approach is no bridge seat.
        Road floodplain=new Road(17,true,0,t->0);
        var wide=BridgeAlignment.fit(floodplain,-37,37,65,100,-80,80,(t,c)->
                Math.abs(t)<36 && !(t>=24 && t<=27)?125:126);
        assert wide!=null && wide.left()==-36 && wide.right()==36;
        for (int t=0;t<=20;t++) {
            int rise=BridgeAlignment.availableRise(t);
            assert t>2 || rise==0;
            assert BridgeAlignment.availableRise(t+1)-rise<=1;
            assert 2*rise<=t;
        }
        for (boolean ew:new boolean[]{false,true}) for (int sign:new int[]{-1,1}) {
            for (int c:new int[]{-894,0,15}) {
                assert BridgeAlignment.deckDepth(sign*2,c,c,c)==0;
                assert BridgeAlignment.deckDepth(3*sign,c-sign,c,c+sign)==0;
                for (int o=-2;o<=2;o++) assert BridgeAlignment.deckDepth(o,c-sign,c,c+sign)>=1;
            }
            Road path=new Road(17,ew,0,t->sign*RoadLayout.clamp(t/3,-8,8));
            // Five dry rows on either bank are still far below the road. The outer corner seats last.
            var terrain=(java.util.function.IntBinaryOperator)(t,c)->{
                if (Math.abs(t)<=4) return 62*2+1;
                return Math.min(84,63+2*(Math.abs(t)-4)-Math.floorMod(c,3))*2;
            };
            var deck=BridgeAlignment.fit(path,-5,5,83,36,-48,48,terrain);
            assert deck!=null && deck.left()<-10 && deck.right()>10;
            for (int foot:new int[]{deck.left(),deck.right()}) for (int o=-2;o<=2;o++)
                assert (terrain.applyAsInt(foot,deck.center(foot)+o)>>1)>=80;
            for (int side:new int[]{-1,1}) {
                int end=side<0?deck.left():deck.right(),bearing=deck.center(end),last=bearing;
                for (int d=1;d<=24;d++) {
                    int c=BridgeAlignment.approach(path.center(end+side*d),bearing,d);
                    assert Math.abs(c-last)<=1 && (d>2 || c==bearing);
                    last=c;
                }
            }
            assert BridgeAlignment.fit(path,-5,5,83,36,-48,48,(t,c)->t>0?125:terrain.applyAsInt(t,c))==null;
            assert BridgeAlignment.fit(path,-5,5,83,36,-48,48,(t,c)->t>0?Integer.MIN_VALUE:terrain.applyAsInt(t,c))==null;
        }
    }

    private static void checkBridgeBays() {
        for (int left=-36;left<=5;left++) for (int length=4;length<=98;length++) {
            int right=left+length;
            for (int phase=0;phase<11;phase++) {
                int lastSupport=left;
                for (int t=left+1;t<right;t++) {
                    var bay=BridgeBay.at(t,Math.max(left,t-25),Math.min(right,t+25),length<=25,length<=16,phase);
                    assert bay.left()>=left && bay.right()<=right && bay.left()<=t && t<=bay.right();
                    assert bay.soffit(t)>=1;
                    if (!bay.masonryPier(t)) {
                        int inward=Integer.compare(bay.right()-t+1,t-bay.left());
                        int outerDepth=2*bay.soffit(t),innerDepth=outerDepth-(bay.bevel(t)?1:0);
                        assert innerDepth>=2*bay.soffit(t+inward);
                    }
                    if (bay.support(t)) {
                        assert length<=25 || Math.min(t-left,right-t)>=5;
                        assert t-lastSupport<=16;
                        lastSupport=t;
                    } else assert bay.left()==lastSupport;
                }
                assert right-lastSupport<=16;
            }
        }
    }
    private static void checkVillageBypass() {
        var corner=new RoadSection.Parcel(-8,-8,8,8,60,80,false);
        var junction=RoadSection.survey(0,0,62,(x,z)->65,java.util.List.of(corner));
        assert !corner.intersects(junction.point().x()-3,junction.point().z()-3,junction.point().x()+3,junction.point().z()+3);
        for (boolean ew:new boolean[]{false,true}) {
            Road road=new Road(38473917L,ew,0);
            int from=48,to=88;
            var town=ew?new RoadSection.Parcel(from,-18,to,18,60,80,false):new RoadSection.Parcel(-18,from,18,to,60,80,false);
            var first=new RoadSection.Junction(road.point(0,0),65);
            var last=new RoadSection.Junction(road.point(SPACING,0),65);
            var section=new RoadSection(road,first,last,62,(x,z)->65,java.util.List.of(town));
            for (int t=1;t<SPACING;t++) {
                int c=section.center(road,t);
                assert Math.abs(c-section.center(road,t-1))<=1;
                if (t>=from && t<=to) assert Math.abs(c)>=21;
            }
        }
    }

    private static void checkTerrainRoutes() {
        for (boolean eastWest : new boolean[]{true,false}) {
            Road road=new Road(98147L,eastWest,-2);
            for (int start : new int[]{-2*SPACING,0,SPACING}) {
                RoadSection plain=new RoadSection(road,start,62,75,75,(x,z)->75);
                var ridge=(java.util.function.IntBinaryOperator)(x,z)->{
                    int t=eastWest?x:z, across=eastWest?z:x;
                    int along=Math.max(0,30-Math.abs(t-start-88));
                    return 75+Math.min(along,Math.max(0,18-Math.abs(across-road.seedCenter(t))));
                };
                RoadSection hill=new RoadSection(road,start,62,75,75,ridge);
                RoadSection coast=new RoadSection(road,start,62,64,64,(x,z)->64);
                int untouched=0,rerouted=0,prev=hill.center(road,start),last=75;
                for (int t=start;t<start+SPACING;t++) {
                    int natural=road.seedCenter(t),chosen=hill.center(road,t),deck=hill.elevation(t);
                    assert plain.center(road,t)==natural && plain.elevation(t)==75;
                    assert coast.center(road,t)==natural && coast.elevation(t)==64;
                    assert Math.abs(chosen-prev)<=1 && Math.abs(deck-last)<=1;
                    assert Math.abs(chosen-natural)<=RoadSection.SHIFT+1;
                    if (t-start<8 || start+SPACING-t<8) assert chosen==natural && deck==75;
                    untouched+=ridge.applyAsInt(eastWest?t:natural,eastWest?natural:t)-75;
                    rerouted+=ridge.applyAsInt(eastWest?t:chosen,eastWest?chosen:t)-75;
                    prev=chosen;last=deck;
                }
                assert rerouted*2<untouched : "road should skirt the ridge";
                RoadSection gorge=new RoadSection(road,start,62,86,86,(x,z)->{
                    int t=(eastWest?x:z)-start;
                    if (t<24 || t>SPACING-24) return 86;
                    return t>=72 && t<=104?64:145;
                });
                assert gorge.elevation(start+88)<=67 : "do not carry the high bank across a river";
                for (int t=start+1;t<start+SPACING;t++)
                    assert Math.abs(gorge.elevation(t)-gorge.elevation(t-1))<=1;
            }
        }
    }
    private static void checkHillsideJunction() {
        // A flat summit has four drops. The lower bench has room to enter and leave in both axes.
        java.util.function.IntBinaryOperator hill=(x,z)->82+Math.max(0,23-Math.max(0,Math.max(Math.abs(x),Math.abs(z))-4)*2);
        var shared=RoadSection.survey(0,0,62,hill);
        assert shared.y()==82 && shared.point().distanceTo(new Point(0,0))<=RoadSection.JUNCTION_SHIFT;
        for (boolean ew:new boolean[]{false,true}) {
            Road road=new Road(7319041,ew,0);
            int cross=shared.point().along(ew);
            var left=new RoadSection(road,new RoadSection.Junction(road.point(-SPACING,0),82),shared,62,hill);
            var right=new RoadSection(road,shared,new RoadSection.Junction(road.point(SPACING,0),82),62,hill);
            assert left.center(road,cross)==shared.point().across(ew) && right.center(road,cross)==left.center(road,cross);
            for (int t=cross-3;t<=cross+3;t++) assert (t<cross?left:right).elevation(t)==shared.y();
            for (int t=-SPACING;t<SPACING-12;t++) {
                int before=(t<cross?left:right).elevation(t),after=(t+12<cross?left:right).elevation(t+12);
                assert Math.abs(after-before)<=4;
            }
        }
    }

    private static void checkPiers() {
        java.util.function.IntPredicate sea=d->d>=0, land=d->d<0;
        java.util.function.IntFunction<PierLayout.Outlet> ocean=d->d>=20?PierLayout.Outlet.OPEN_SEA:PierLayout.Outlet.COAST;
        java.util.function.IntUnaryOperator bed=d->d<0?65:54;
        assert PierLayout.suitableShore(62,64,sea,land,bed,ocean);
        assert PierLayout.suitableShore(62,68,sea,land,bed,ocean);
        assert !PierLayout.suitableShore(62,69,sea,land,bed,ocean); // cliff
        assert !PierLayout.suitableShore(62,64,sea,land,bed,d->PierLayout.Outlet.COAST); // inland lake
        assert !PierLayout.suitableShore(62,64,sea,land,bed,d->d==32?PierLayout.Outlet.PACK_ICE:ocean.apply(d)); // ice across the outlet
        assert !PierLayout.suitableShore(62,64,d->false,land,bed,ocean); // freshwater inlet
        assert !PierLayout.suitableShore(62,64,sea,land,d->d==28?62:bed.applyAsInt(d),ocean); // opposite bank
        assert !PierLayout.suitableShore(62,64,d->sea.test(d) && d!=4,land,bed,ocean); // disconnected water
        assert !PierLayout.suitableShore(62,64,d->true,d->false,d->54,ocean); // offshore
        assert !PierLayout.suitableShore(62,64,sea,d->false,d->54,ocean); // no shore behind the road
        assert !PierLayout.suitableShore(62,64,d->sea.test(d) || d==-6,land,bed,ocean); // narrow spit
        assert !PierLayout.suitableShore(62,64,sea,land,d->d==-2?60:d==-8?61:d==-16?62:bed.applyAsInt(d),ocean); // exposed tidal boulder
        assert PierLayout.suitableShore(62,64,sea,land,d->d==-2?60:bed.applyAsInt(d),ocean); // supported land behind a shallow bay
        // Two approaches compete for one cove on the server seed, regardless of the order chunks open.
        assert PierLayout.hasHarbourPriority(new Road(20261121L,false,9),1790,-1);
        assert !PierLayout.hasHarbourPriority(new Road(20261121L,true,10),1612,-1);
        for (int x=-16;x<16;x++) for (int z=-16;z<16;z++) {
            for (boolean eastWest:new boolean[]{true,false}) for (int sign:new int[]{-1,1}) {
                for (int side:new int[]{-1,1}) for (int rise=-2;rise<=4;rise++) {
                    var pier=new PierLayout(new Point(x,z),eastWest,sign,side,62,64+rise);
                    assert pier.floor(0)==64+rise && pier.floor(6)==64;
                    for (int s=0;s<=PierLayout.LENGTH;s++) {
                        assert Math.abs(pier.floor(s+1)-pier.floor(s))<=1;
                        assert pier.platform(s,0);
                        for (int u:new int[]{PierLayout.MIN_SIDE,PierLayout.MAX_SIDE}) {
                            var p=pier.point(s,u);
                            assert Math.abs((p.x()>>4)-(x>>4))<=1 && Math.abs((p.z()>>4)-(z>>4))<=1;
                        }
                    }
                    assert pier.point(0,0).equals(pier.shore());
                }
            }
        }
    }
}
