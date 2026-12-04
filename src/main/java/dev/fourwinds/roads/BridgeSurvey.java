package dev.fourwinds.roads;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import static dev.fourwinds.roads.RoadLayout.*;

/** Reads the pre-decoration riverbed. Every tile of a crossing sees the same two banks. */
final class BridgeSurvey {
    private static final int DRY=Integer.MIN_VALUE, APPROACH=48, LANDING=10, MAX_RIVER_WIDTH=112;
    private static final int GULLY_DEPTH=6, WIDEST_GULLY=20;
    private static final int TURN=24;
    /** One row of a crossing. {@code dress} is how the builders dressed it when road styles are on, else null. */
    record Span(int y,int center,boolean timber,BridgeBay bay,RoadMaterials palette,BridgeDress dress) {
        Span(int y,int center,boolean timber,BridgeBay bay,RoadMaterials palette) { this(y,center,timber,bay,palette,null); }
    }
    private record Crossing(BridgeAlignment deck,BridgeBay seats,int y,boolean timber,boolean singleArch,RoadMaterials palette,
                            BridgeDress dress) {
        Span row(int t) {
            if (dress!=null && !dress.carries(t)) return null;
            BridgeBay bay=null;
            if (seats!=null && t>=seats.left() && t<=seats.right())
                bay=singleArch?seats:BridgeBay.at(t,seats.left(),seats.right(),true,timber,0);
            return new Span(y,deck.center(t),timber,bay,palette,dress);
        }
    }
    private final RoadNetwork world;
    private final Route route;

    private final Map<Integer,Integer> water=new HashMap<>(), shelves=new HashMap<>(), surfaces=new HashMap<>();
    private final Map<Integer,Span> spans=new HashMap<>();
    private final Map<Integer,Crossing> crossings=new HashMap<>();
    private final Map<Integer,BridgeBay> viaducts=new HashMap<>();
    private final Map<Integer,Boolean> gaps=new HashMap<>();
    private final Map<Point,Integer> soundings=new HashMap<>();
    private final Map<Integer,Integer> centers=new HashMap<>();
    private final Map<Integer,Integer> departures=new HashMap<>();
    private final Map<Integer,Boolean> landings=new HashMap<>();

    // A survey belongs to one route. It runs once, on one thread, before the route's tiles are placed.
    BridgeSurvey(RoadNetwork world,Route route) {
        this.world=world;
        this.route=route;
    }
    private int surface(Point p) { return world.ground.surface(p.x(),p.z()); }
    private String quarry(Point p) { return world.ground.quarry(p.x(),p.z()); }
    private RoadMaterials stone(String rock) { return RoadMaterials.construction(world.tfc,rock); }
    // The nearer end of the route, where it meets a street, a crossroads or a track.
    private int nearestEnd(int t) { return Math.abs(t-route.start())<=Math.abs(t-route.end())?route.start():route.end(); }

    private int water(int t) {
        return water.computeIfAbsent(t,key->{
            if (!route.contains(key)) return DRY;
            Point p=route.point(key,0);
            int survey=surface(p);
            if (!Column.wet(survey)) return DRY;
            int y=Column.top(survey);
            return world.places.ocean(p.x(),y,p.z())?DRY:y;
        });
    }

    private int shelf(int t) {
        return shelves.computeIfAbsent(t,key->{
            int y=water(key);
            if (y!=DRY) return y;
            if (!route.contains(key)) return DRY;
            // Carry the same span across low gravel bars between arms of a braided stream.
            int l=key-1,r=key+1;
            while (key-l<=3 && water(l)==DRY) l--;
            while (r-key<=3 && water(r)==DRY) r++;
            if (r-l>4 || water(l)==DRY || water(l)!=water(r)) return DRY;
            int level=water(l);
            for (int i=l+1;i<r;i++) {
                int ground=surface(route.point(i,0));
                if (Column.top(ground)>level+2) return DRY;
            }
            return level;
        });
    }

    private boolean channel(int t) {
        return shelf(t)!=DRY && (shelf(t-1)!=DRY && shelf(t+1)!=DRY || shelf(t-1)!=DRY && shelf(t-2)!=DRY
                || shelf(t+1)!=DRY && shelf(t+2)!=DRY);
    }

    Span span(int t) {
        Span guide=guide(t);
        return guide!=null && guide.bay()!=null?guide:null;
    }

    // A surveyed line can run out onto dry ground. Keep its alignment through the landing.
    private Span guide(int t) {
        if (spans.containsKey(t)) return spans.get(t);
        Span result=null;
        if (channel(t)) {
            var fit=crossing(t);
            if (fit==null) result=measure(t);
            else if (fit.deck.distance(t)==0) result=fit.row(t);
        } else if (route.contains(t)) {
            // Follow the same drawing past the waterline, up to the actual rock seat.
            for (int side:new int[]{-1,1}) {
                for (int d=1;d<=BridgeAlignment.BANK_SEARCH+1;d++) {
                    int wet=t+side*d;
                    if (!channel(wet)) continue;
                    var fit=crossing(wet);
                    if (fit!=null && fit.deck.distance(t)==0) result=fit.row(t);
                    break;
                }
                if (result!=null) break;
            }
        }
        spans.put(t,result);
        return result;
    }

    private int original(int t,int across) {
        Point p=route.eastWest()?new Point(t,across):new Point(across,t);
        return soundings.computeIfAbsent(p,key->surface(key));
    }

    private Crossing crossing(int wet) {
        if (crossings.containsKey(wet)) return crossings.get(wet);
        int left=wet-1,right=wet+1;
        while (wet-left<=MAX_RIVER_WIDTH && shelf(left)!=DRY) left--;
        while (right-wet<=MAX_RIVER_WIDTH && shelf(right)!=DRY) right++;
        Crossing result=null;
        if (right-left<=MAX_RIVER_WIDTH && bank(wet,-1)!=DRY && bank(wet,1)!=DRY) result=fit(left,right,shelf(wet));
        for (int t=left+1;t<right;t++) crossings.put(t,result);
        return result;
    }

    private int deckHeight(int left,int right,int grade,int waterY,boolean timber) {
        int highBank=waterY;
        for (int d:new int[]{0,4,8}) {
            int a=original(left-d,route.center(left-d)),b=original(right+d,route.center(right+d));
            if (!Column.wet(a)) highBank=Math.max(highBank,Column.top(a));
            if (!Column.wet(b)) highBank=Math.max(highBank,Column.top(b));
        }
        // Floodplain banks need a low crown above the channel, even when a distant grade knot sits on a hill.
        int lowShore=Math.min(Column.top(original(left,route.center(left))),Column.top(original(right,route.center(right))));
        int clearance=waterY+(timber?2:3);
        // A hill behind one bank need not lift the whole crossing over the opposite floodplain.
        if (grade<=waterY+6 && lowShore>=waterY && lowShore<=waterY+2)
            return Math.max(clearance,Math.min(grade,lowShore+1));
        if (highBank<=waterY+3) return Math.max(clearance,Math.min(grade,highBank+1));
        return Math.max(grade,waterY+(timber?2:4));
    }

    private Crossing fit(int left,int right,int waterY) {
        int junction=nearestEnd((left+right)/2);
        int bankGrade=(route.elevation(left)+route.elevation(right)+1)/2;
        boolean timber=route.width()<5 && right-left<=16 && bankGrade<=waterY+5
                && (junction<left-LANDING || junction>right+LANDING);
        int y=deckHeight(left,right,bankGrade,waterY,timber);
        int leftTie=dryTie(left,-1),rightTie=dryTie(right,1);
        var deck=BridgeAlignment.fit(route,left,right,y,junction,leftTie,rightTie,this::original);
        if (deck==null) return null;
        if (timber && deck.right()-deck.left()>20) {
            timber=false;
            y=deckHeight(left,right,bankGrade,waterY,false);
            deck=BridgeAlignment.fit(route,left,right,y,junction,leftTie,rightTie,this::original);
            if (deck==null) return null;
        }
        for (int t=deck.left();t<=deck.right();t++) {
            int c=deck.center(t),surface=original(t,c);
            if (Column.wet(surface) && world.places.ocean(route.eastWest()?t:c,Column.top(surface),route.eastWest()?c:t)) return null;
        }
        int end=route.elevation(left)>=route.elevation(right)?deck.left():deck.right();
        Point seat=route.point(end,deck.center(end)-route.center(end));
        String stone=!world.tfc?"andesite":quarry(seat);
        boolean singleArch=!timber && y-waterY>=8 && deck.right()-deck.left()<=30;
        BridgeBay seats=timber?deck.timberBanks(route.width(),y,this::original):new BridgeBay(deck.left(),deck.right());
        var crossing=new Crossing(deck,seats,y,timber,singleArch,stone(stone),null);
        if (!RoadConfig.styles() && !BridgeDress.dumping()) return crossing;
        var styled=restyle(crossing,left,right,waterY,junction,bankGrade);
        return RoadConfig.styles()?styled:crossing;
    }

    // ---- the builders' choice (road styles) ------------------------------------------------------------------

    // A ford: water this many rows wide at most, a creek or a broad shallow reach, one block deep, between banks the
    // road comes down to without a cutting deeper than FORD_CUT. A trestle: a deck this high over a stream this narrow, in a ravine this long. A
    // covered bridge: no higher than this over the water, no longer than these, and roofed over at least COVER_MIN rows.
    private static final int FORD_WIDTH=20, FORD_REACH=10, FORD_CUT=2;
    private static final int TRESTLE_HEIGHT=6, TRESTLE_STREAM=8, TRESTLE_LENGTH=28;
    private static final int COVER_HEIGHT=9, COVER_TIMBER=20, COVER_STONE=32, COVER_MIN=6;
    private static final int BOOTH_LENGTH=24;

    /**
     * The crossing as the builders of this road would make it: a ford or a trestle on a lesser road, a covered bridge in
     * snowy country or deep forest, and a keeper's booth by a long bridge on a main road. The deck's line and seats stay
     * as surveyed; a ford keeps only the water rows and lies at the water surface. Null dress: built as in 0.3.
     */
    private Crossing restyle(Crossing plain,int left,int right,int waterY,int junction,int bankGrade) {
        var look=RouteCharacter.of(world,route);
        var deck=plain.deck();
        int mid=Math.floorDiv(deck.left()+deck.right(),2),length=deck.right()-deck.left(),stream=right-left-1;
        var style=look.style(mid);
        var importance=look.importance();
        boolean lesser=importance==RouteImportance.ORDINARY || importance==RouteImportance.MINOR;
        boolean clear=junction<left-LANDING || junction>right+LANDING;
        long salt=world.seed^(route.route()*0x9e3779b97f4a7c15L)^(mid*0xc2b2ae3d27d4eb4fL)^0x5b1d6e0fL;
        var wood=look.region(mid).timber();
        Crossing chosen=plain;
        String why="";
        int depth=lesser && clear && style!=RoadStyle.SNOWY && stream<=FORD_WIDTH && bankGrade<=waterY+3?fordDepth(deck,left,right,waterY):-1;
        if (depth==1) {
            chosen=new Crossing(deck,new BridgeBay(left+1,right-1),waterY,true,false,plain.palette(),
                    BridgeDress.ford(left+1,right-1,waterY,salt));
        } else if (lesser && !plain.timber() && plain.y()-waterY>=TRESTLE_HEIGHT && stream<=TRESTLE_STREAM && length<=TRESTLE_LENGTH) {
            var seats=deck.timberBanks(route.width(),plain.y(),this::original);
            if (seats!=null) chosen=new Crossing(deck,seats,plain.y(),true,false,plain.palette(),
                    BridgeDress.trestle(deck.left(),deck.right(),plain.y(),deck.line().skew()==0,wood,salt));
            else why="no trestle seats";
        } else if ((style==RoadStyle.SNOWY || style==RoadStyle.DEEP_FOREST) && look.style(deck.left())==style
                && look.style(deck.right())==style && plain.seats()!=null) {
            int width=plain.timber()?route.width():5;
            int[] run=coverRun(deck,plain.seats(),plain.y(),width,mid);
            if (route.width()<4) why="track too narrow to cover";
            else if (deck.line().skew()!=0) why="skewed deck";
            else if (!clear) why="junction";
            else if (plain.y()-waterY>COVER_HEIGHT) why="too high to cover";
            else if (length>(plain.timber()?COVER_TIMBER:COVER_STONE)) why="too long to cover";
            else if (run==null) why="banks in the way of a roof";
            else chosen=new Crossing(deck,plain.seats(),plain.y(),plain.timber(),plain.singleArch(),plain.palette(),
                    BridgeDress.covered(deck.left(),deck.right(),plain.y(),run[0],run[1],deck.center(mid),width,
                            wood==RegionCharacter.Wood.BIRCH?RegionCharacter.Wood.SPRUCE:wood,false,salt));
        }
        if (importance==RouteImportance.MAIN && length>=BOOTH_LENGTH && chosen.dress()==null)
            chosen=new Crossing(deck,plain.seats(),plain.y(),plain.timber(),plain.singleArch(),plain.palette(),
                    BridgeDress.classic(deck.left(),deck.right(),plain.y(),salt));
        else if (importance==RouteImportance.MAIN && length>=BOOTH_LENGTH && chosen.dress().kind==BridgeDress.Kind.COVERED)
            chosen=new Crossing(deck,chosen.seats(),chosen.y(),chosen.timber(),chosen.singleArch(),chosen.palette(),chosen.dress().withBooth());
        if (BridgeDress.dumping()) {
            Point a=route.point(deck.left(),deck.center(deck.left())-route.center(deck.left()));
            Point b=route.point(deck.right(),deck.center(deck.right())-route.center(deck.right()));
            var d=chosen.dress();
            BridgeDress.dump(route.route()+":"+deck.left()+":"+deck.right(),"bridge route="+route.route()+" "+route.tier()+" "+importance
                    +" style="+style+" kind="+(d==null?(plain.timber()?"TIMBER":"STONE"):d.kind+(d.kind==BridgeDress.Kind.CLASSIC?(plain.timber()?"-TIMBER":"-STONE"):""))
                    +(d!=null && d.booth?"+booth":"")+" from="+a.x()+","+a.z()+" to="+b.x()+","+b.z()+" length="+length+" stream="+stream
                    +" water="+waterY+" deck="+plain.y()+" banks="+bankGrade+" depth="+(depth<0?fordDepth(deck,left,right,waterY):depth)
                    +" skew="+deck.line().skew()+" singleArch="+plain.singleArch()+" junction="+(clear?"clear":"near")
                    +(d!=null && d.kind==BridgeDress.Kind.COVERED?" cover="+d.coverFrom+".."+d.coverTo:"")+(why.isEmpty()?"":" note="+why.replace(' ','_')));
        }
        return chosen;
    }

    /**
     * How deep the stream is across the deck's line: the deepest water over the bed at the centre and the two edges, or
     * 0 where it cannot be told, or -1 where the water is not one surface between low banks the road can come down to.
     */
    private int fordDepth(BridgeAlignment deck,int left,int right,int waterY) {
        if (world.tfc) return 0;
        for (int side:new int[]{-1,1}) for (int d=0;d<=FORD_REACH;d++) {
            int t=side<0?left-d:right+d;
            if (!route.contains(t)) continue;
            int ground=original(t,route.center(t));
            if (!Column.wet(ground) && Column.top(ground)>waterY+BridgeAlignment.availableRise(d+1)+FORD_CUT) return -1;
        }
        int deepest=0;
        for (int t=left+1;t<right;t++) for (int off=-1;off<=1;off++) {
            if (off!=0 && (t-left)%2!=0) continue;
            int c=deck.center(t)+off;
            int top=original(t,c);
            if (!Column.wet(top)) { if (Column.top(top)>waterY+1) return -1; continue; }
            if (Column.top(top)!=waterY) return -1;
            Point p=route.eastWest()?new Point(t,c):new Point(c,t);
            deepest=Math.max(deepest,waterY-world.ground.bed(p.x(),p.z()));
            if (deepest>1) return deepest;
        }
        return deepest;
    }

    /**
     * The rows a roof can cover, around the middle of the deck: every column from eave to eave stands over ground or
     * water no higher than the deck, so neither walls nor eaves meet a bank. Null when fewer than COVER_MIN rows qualify.
     */
    private int[] coverRun(BridgeAlignment deck,BridgeBay seats,int y,int width,int mid) {
        int lo=mid,hi=mid;
        if (!roofClear(deck,mid,y,width)) return null;
        while (lo-1>=Math.max(deck.left(),seats.left()) && roofClear(deck,lo-1,y,width)) lo--;
        while (hi+1<=Math.min(deck.right(),seats.right()) && roofClear(deck,hi+1,y,width)) hi++;
        return hi-lo+1>=COVER_MIN?new int[]{lo,hi}:null;
    }

    private boolean roofClear(BridgeAlignment deck,int t,int y,int width) {
        for (int off=RoadLayout.edge(width,-1)-1;off<=RoadLayout.edge(width,1)+1;off++)
            if (Column.top(original(t,deck.center(t)+off))>y) return false;
        return true;
    }

    // Two nearby rivers share a dry point on the original road so their approaches always meet.
    private int dryTie(int bank,int side) {
        for (int d=1;d<=2*TURN;d++) if (channel(bank+side*d)) return bank+side*(d/2);
        return bank+side*(TURN+BridgeAlignment.BANK_SEARCH);
    }

    Span built(int t) {
        Span s=span(t);
        if (s!=null) return s;
        Span bank=channel(t-1) && crossing(t-1)==null?span(t-1):null;
        if (bank==null && channel(t+1) && crossing(t+1)==null) bank=span(t+1);
        return bank==null?null:new Span(bank.y,center(t),bank.timber,new BridgeBay(t,t+1),bank.palette);
    }

    boolean reachesLand(int t) {
        if (!channel(t) && span(t)!=null) return true;
        return landings.computeIfAbsent(t,k->{
            int left=bank(k,-1);
            if (left==DRY) return false;
            int right=bank(k,1);
            return right!=DRY && right-left<=MAX_RIVER_WIDTH;
        });
    }

    private int bank(int t,int side) {
        // A river biome can run well out into a bay. Its boundary in the water is no abutment.
        int dry=0;
        for (int d=0;d<=MAX_RIVER_WIDTH+2;d++) {
            int i=t+side*d;
            if (!route.contains(i)) return DRY;
            Point p=route.point(i,0);
            int original=surface(p);
            if (Column.wet(original) && water(i)==DRY) return DRY;
            dry=d>0 && !Column.wet(original) && shelf(i)==DRY?dry+1:0;
            if (dry==2) return i-side;
        }
        return DRY;
    }

    boolean surveyedWet(int t) {
        return Column.wet(surface(route.point(t,0)));
    }

    private Span measure(int t) {
        int l=t-1,r=t+1;
        while (t-l<=MAX_RIVER_WIDTH && shelf(l)!=DRY) l--;
        while (r-t<=MAX_RIVER_WIDTH && shelf(r)!=DRY) r++;
        boolean whole=r-l<=MAX_RIVER_WIDTH && shelf(l)==DRY && shelf(r)==DRY;
        int end=nearestEnd(t);
        boolean junction=!whole || end>=l-LANDING && end<=r+LANDING;
        int waterY=shelf(t),y=waterY+5,center=route.center(t);
        int left=whole?route.elevation(l):waterY+5;
        int right=whole?route.elevation(r):waterY+5;
        int design=(left+right+1)/2;
        // A highway above a gorge crosses at the bank grade. Only low, short crossings use timber piles.
        boolean timber=whole && !junction && route.width()<5 && r-l<=16 && design<=waterY+5;
        if (whole) y=deckHeight(l,r,design,waterY,timber);
        String stone="andesite";
        if (whole && !junction) {
            int lc=route.center(l),rc=route.center(r);
            center=RoadLayout.clamp(RoadSection.interpolate(lc,rc,t-l,r-l),center-BridgeAlignment.MAX_SHIFT,center+BridgeAlignment.MAX_SHIFT);
            int lowBank=Math.min(Column.top(surface(route.point(l,0))),Column.top(surface(route.point(r,0))));
            if (!timber && y-lowBank<5 && world.tfc)
                stone=quarry(route.point(left>=right?l:r,0));
        }
        int phase=roll(world.seed,route.route(),route.eastWest()?19:23,11);
        return new Span(y,center,timber,BridgeBay.at(t,l,r,whole,timber,phase),stone(stone));
    }

    int grade(int t) { return surfaces.computeIfAbsent(t,this::approach); }

    /** The grade a tile is laid at: the approach grade, brought level with whatever each end meets. */
    int finalGrade(int t) {
        int y=grade(t);
        if (span(t)!=null) return y;
        for (var end:new Route.Terminal[]{route.first(),route.last()}) {
            int d=Math.abs(t-(end==route.first()?route.start():route.end()));
            if (d>24) continue;
            // A crossroads and the bend where one leg hands over to the next are laid level.
            int flat=end.kind()==Route.End.WAYPOINT || end.kind()==Route.End.JUNCTION || end.kind()==Route.End.TEE?3:1;
            y=RoadLayout.clamp(y,end.height()-Math.max(0,d-flat),end.height()+Math.max(0,d-flat));
        }
        return y;
    }

    int center(int t) { return centers.computeIfAbsent(t,this::alignment); }

    private int alignment(int t) {
        Span here=guide(t);
        if (here!=null) return here.center;
        int wanted=route.center(t),lo=Integer.MIN_VALUE,hi=Integer.MAX_VALUE;
        int left=0,right=0,leftDistance=0,rightDistance=0;
        for (int side:new int[]{-1,1}) {
            for (int d=1;d<TURN;d++) {
                Span s=guide(t+side*d);
                if (s==null) continue;
                if (side<0) {left=s.center;leftDistance=d;}
                else {right=s.center;rightDistance=d;}
                int projected=BridgeAlignment.approach(wanted,s.center,d);
                if (projected>wanted) lo=Math.max(lo,projected);
                if (projected<wanted) hi=Math.min(hi,projected);
                break;
            }
        }
        return lo<=hi?RoadLayout.clamp(wanted,lo,hi)
                :RoadSection.interpolate(left,right,leftDistance,leftDistance+rightDistance);
    }

    private int approach(int t) {
        Span here=guide(t);
        if (here!=null) return here.y;
        int wanted=landGrade(t);
        int left=1,right=1;
        while (left<APPROACH && guide(t-left)==null) left++;
        while (right<APPROACH && guide(t+right)==null) right++;
        if (left==APPROACH && right==APPROACH) return wanted;
        return BridgeAlignment.approachGrade(wanted,left,left==APPROACH?null:guide(t-left).y,
                right,right==APPROACH?null:guide(t+right).y);
    }

    // The road keeps to the land: it follows the planned line, eased down into each hollow and up over
    // each knoll, so it is laid on the ground or on a low bank rather than carried over it.
    private int landGrade(int t) {
        return (int)Math.round(route.exactElevation(t)+RoutePlanner.follow(this::departure,t));
    }

    // The ground less the planned grade on the centre line, with a lone spike or pit smoothed away.
    private int departure(int t) {
        return departures.computeIfAbsent(t,k->{
            int[] near=new int[7];
            int n=0;
            for (int i=k-3;i<=k+3;i++) {
                if (!route.contains(i)) continue;
                int g=original(i,route.center(i));
                if (Column.wet(g)) continue;
                near[n++]=Column.top(g)-route.elevation(i);
            }
            if (n<4) return RoutePlanner.UNKNOWN;
            Arrays.sort(near,0,n);
            return near[n/2];
        });
    }

    private boolean gap(int t) {
        return gaps.computeIfAbsent(t,k->{
            if (!route.contains(k) || built(k)!=null) return false;
            int c=center(k),g=original(k,c);
            if (Column.wet(g)) return false;
            int y=finalGrade(k);
            return y-Column.top(g)>=GULLY_DEPTH;
        });
    }

    // Only a narrow gully or ravine is bridged. A wider hollow is crossed on an earth bank.
    BridgeBay viaduct(int t) {
        if (viaducts.containsKey(t)) return viaducts.get(t);
        BridgeBay bay=null;
        if (gap(t)) {
            int l=t,r=t;
            while (t-l<=WIDEST_GULLY && gap(l-1)) l--;
            while (r-t<=WIDEST_GULLY && gap(r+1)) r++;
            // A one- to three-block cleft is carried by the two neighbouring banks.
            if (r-l<3) bay=new BridgeBay(l-1,r+1);
            else if (r-l<=WIDEST_GULLY) bay=BridgeBay.at(t,l,r,true,route.width()<5,0);
        }
        viaducts.put(t,bay);
        return bay;
    }
}
