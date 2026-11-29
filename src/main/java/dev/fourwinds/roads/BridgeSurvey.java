package dev.fourwinds.roads;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import static dev.fourwinds.roads.RoadLayout.*;

/** Reads the pre-decoration riverbed. Every tile of a crossing sees the same two banks. */
final class BridgeSurvey {
    private static final int DRY=Integer.MIN_VALUE, APPROACH=48, LANDING=10, MAX_RIVER_WIDTH=112;
    private static final int GULLY_DEPTH=6, WIDEST_GULLY=20;
    private static final int TURN=24;
    record Span(int y,int center,boolean timber,BridgeBay bay,RoadMaterials palette) {}
    private record Crossing(BridgeAlignment deck,BridgeBay seats,int y,boolean timber,boolean singleArch,RoadMaterials palette) {
        Span row(int t) {
            BridgeBay bay=null;
            if (seats!=null && t>=seats.left() && t<=seats.right())
                bay=singleArch?seats:BridgeBay.at(t,seats.left(),seats.right(),true,timber,0);
            return new Span(y,deck.center(t),timber,bay,palette);
        }
    }
    private final RoadNetwork world;
    private final Route route;
    private final Channel channel;

    // A survey belongs to one route. It runs once, on one thread, before the route's tiles are placed.
    BridgeSurvey(RoadNetwork world,Route route) {
        this.world=world;
        this.route=route;
        channel=new Channel(route);
    }
    Channel channel() { return channel; }
    private int surface(Point p) { return world.ground.surface(p.x(),p.z()); }
    private String quarry(Point p) { return world.quarry(p.x(),p.z()); }
    private RoadMaterials stone(String rock) { return RoadMaterials.construction(world.tfc,rock); }
    // The nearer end of the route, where it meets a street, a crossroads or a track.
    private int nearestEnd(int t) { return Math.abs(t-route.start())<=Math.abs(t-route.end())?route.start():route.end(); }

    final class Channel {
        private final Path path;
        private final Map<Integer,Integer> water=new HashMap<>(), shelves=new HashMap<>(), surfaces=new HashMap<>();
        private final Map<Integer,Span> spans=new HashMap<>();
        private final Map<Integer,Crossing> crossings=new HashMap<>();
        private final Map<Integer,BridgeBay> viaducts=new HashMap<>();
        private final Map<Integer,Boolean> gaps=new HashMap<>();
        private final Map<Point,Integer> soundings=new HashMap<>();
        private final Map<Integer,Integer> centers=new HashMap<>();
        private final Map<Integer,Integer> departures=new HashMap<>();
        private final Map<Integer,Boolean> landings=new HashMap<>();
        Channel(Path path) { this.path=path; }

        private int water(int t) {
            return water.computeIfAbsent(t,key->{
                if (!path.contains(key)) return DRY;
                Point p=path.point(key,0);
                int survey=surface(p);
                if (survey==DRY || (survey&1)==0) return DRY;
                int y=survey>>1;
                return world.ocean(p.x(),y,p.z())?DRY:y;
            });
        }

        private int shelf(int t) {
            return shelves.computeIfAbsent(t,key->{
                int y=water(key);
                if (y!=DRY) return y;
                if (!path.contains(key)) return DRY;
                // Carry the same span across low gravel bars between arms of a braided stream.
                int l=key-1,r=key+1;
                while (key-l<=3 && water(l)==DRY) l--;
                while (r-key<=3 && water(r)==DRY) r++;
                if (r-l>4 || water(l)==DRY || water(l)!=water(r)) return DRY;
                int level=water(l);
                for (int i=l+1;i<r;i++) {
                    int ground=surface(path.point(i,0));
                    if (ground==DRY || (ground>>1)>level+2) return DRY;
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
            } else if (path.contains(t)) {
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
            Point p=path.eastWest()?new Point(t,across):new Point(across,t);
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
                int a=original(left-d,path.center(left-d)),b=original(right+d,path.center(right+d));
                if ((a&1)==0) highBank=Math.max(highBank,a>>1);
                if ((b&1)==0) highBank=Math.max(highBank,b>>1);
            }
            // Floodplain banks need a low crown above the channel, even when a distant grade knot sits on a hill.
            int lowShore=Math.min(original(left,path.center(left))>>1,original(right,path.center(right))>>1);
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
            boolean timber=path.width()<5 && right-left<=16 && bankGrade<=waterY+5
                    && (junction<left-LANDING || junction>right+LANDING);
            int y=deckHeight(left,right,bankGrade,waterY,timber);
            int leftTie=dryTie(left,-1),rightTie=dryTie(right,1);
            var deck=BridgeAlignment.fit(path,left,right,y,junction,leftTie,rightTie,this::original);
            if (deck==null) return null;
            if (timber && deck.right()-deck.left()>20) {
                timber=false;
                y=deckHeight(left,right,bankGrade,waterY,false);
                deck=BridgeAlignment.fit(path,left,right,y,junction,leftTie,rightTie,this::original);
                if (deck==null) return null;
            }
            for (int t=deck.left();t<=deck.right();t++) {
                int c=deck.center(t),surface=original(t,c);
                if ((surface&1)!=0 && world.ocean(path.eastWest()?t:c,surface>>1,path.eastWest()?c:t)) return null;
            }
            int end=route.elevation(left)>=route.elevation(right)?deck.left():deck.right();
            Point seat=path.point(end,deck.center(end)-path.center(end));
            String stone=!world.tfc?"andesite":quarry(seat);
            boolean singleArch=!timber && y-waterY>=8 && deck.right()-deck.left()<=30;
            BridgeBay seats=timber?deck.timberBanks(path.width(),y,this::original):new BridgeBay(deck.left(),deck.right());
            return new Crossing(deck,seats,y,timber,singleArch,stone(stone));
        }

        // Two nearby rivers share a dry point on the original road so their approaches always meet.
        private int dryTie(int bank,int side) {
            for (int d=1;d<=2*TURN;d++) if (channel(bank+side*d)) return bank+side*(d/2);
            return bank+side*(TURN+BridgeAlignment.BANK_SEARCH);
        }

        Span junctionSpan(int t) {
            for (int d=0;d<=3;d++) {
                Span s=span(t-d);
                if (s==null && d!=0) s=span(t+d);
                if (s!=null) return s;
            }
            return null;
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
                if (!path.contains(i)) return DRY;
                Point p=path.point(i,0);
                int original=surface(p);
                if (original==DRY || (original&1)!=0 && water(i)==DRY) return DRY;
                dry=d>0 && (original&1)==0 && shelf(i)==DRY?dry+1:0;
                if (dry==2) return i-side;
            }
            return DRY;
        }

        boolean surveyedWet(int t) {
            int surface=surface(path.point(t,0));
            return surface!=DRY && (surface&1)!=0;
        }

        private Span measure(int t) {
            int l=t-1,r=t+1;
            while (t-l<=MAX_RIVER_WIDTH && shelf(l)!=DRY) l--;
            while (r-t<=MAX_RIVER_WIDTH && shelf(r)!=DRY) r++;
            boolean whole=r-l<=MAX_RIVER_WIDTH && shelf(l)==DRY && shelf(r)==DRY;
            int end=nearestEnd(t);
            boolean junction=!whole || end>=l-LANDING && end<=r+LANDING;
            int waterY=shelf(t),y=waterY+5,center=path.center(t);
            int left=whole?route.elevation(l):waterY+5;
            int right=whole?route.elevation(r):waterY+5;
            int design=(left+right+1)/2;
            // A highway above a gorge crosses at the bank grade. Only low, short crossings use timber piles.
            boolean timber=whole && !junction && path.width()<5 && r-l<=16 && design<=waterY+5;
            if (whole) y=deckHeight(l,r,design,waterY,timber);
            String stone="andesite";
            if (whole && !junction) {
                int lc=path.center(l),rc=path.center(r);
                center=RoadLayout.clamp(RoadSection.interpolate(lc,rc,t-l,r-l),center-BridgeAlignment.MAX_SHIFT,center+BridgeAlignment.MAX_SHIFT);
                int lowBank=Math.min(surface(path.point(l,0))>>1,
                        surface(path.point(r,0))>>1);
                if (!timber && y-lowBank<5 && !!world.tfc)
                    stone=quarry(path.point(left>=right?l:r,0));
            }
            int route=path.route();
            int phase=roll(world.seed,route,path.eastWest()?19:23,11);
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

        int deckDepth(int t,int offset) {
            Span s=built(t);
            int width=s==null || s.timber()?path.width():5;
            return BridgeAlignment.deckDepth(width,offset,center(t-1),center(t),center(t+1));
        }

        boolean landingTrack(int t,int offset) {
            if (Math.abs(offset)!=2) return false;
            for (int d=1;d<=2;d++) for (int side:new int[]{-1,1}) {
                int row=t+side*d;
                if ((built(row)!=null || viaduct(row)!=null) && deckDepth(row,offset+center(t)-center(row))>=1) return true;
            }
            return false;
        }

        int constrainLanding(int t,int wanted) {
            int low=Integer.MIN_VALUE,high=Integer.MAX_VALUE,left=0,leftDistance=0;
            for (int side:new int[]{-1,1}) for (int d=1;d<=24;d++) {
                var deck=span(t+side*d);
                if (deck==null) continue;
                int rise=BridgeAlignment.availableRise(d);
                low=Math.max(low,deck.y-rise);
                high=Math.min(high,deck.y+rise);
                if (side<0) { left=deck.y;leftDistance=d; }
                else if (low>high) return RoadSection.interpolate(left,deck.y,leftDistance,leftDistance+d);
                break;
            }
            return RoadLayout.clamp(wanted,low,high);
        }

        Point point(int t,int offset) {
            int c=center(t)+offset;
            return path.eastWest()?new Point(t,c):new Point(c,t);
        }

        private int alignment(int t) {
            Span here=guide(t);
            if (here!=null) return here.center;
            int wanted=path.center(t),lo=Integer.MIN_VALUE,hi=Integer.MAX_VALUE;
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
                    if (!path.contains(i)) continue;
                    int g=original(i,path.center(i));
                    if (g==DRY || (g&1)!=0) continue;
                    near[n++]=(g>>1)-route.elevation(i);
                }
                if (n<4) return RoutePlanner.UNKNOWN;
                java.util.Arrays.sort(near,0,n);
                return near[n/2];
            });
        }

        private boolean gap(int t) {
            return gaps.computeIfAbsent(t,k->{
                if (!path.contains(k) || built(k)!=null) return false;
                int c=center(k),g=original(k,c);
                if (g==DRY || (g&1)!=0) return false;
                int y=finalGrade(k);
                return y-(g>>1)>=GULLY_DEPTH;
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
                else if (r-l<=WIDEST_GULLY) bay=BridgeBay.at(t,l,r,true,path.width()<5,0);
            }
            viaducts.put(t,bay);
            return bay;
        }
    }
}
