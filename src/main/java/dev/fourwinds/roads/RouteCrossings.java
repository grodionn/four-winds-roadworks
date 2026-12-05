package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static dev.fourwinds.roads.RoadLayout.*;
import static dev.fourwinds.roads.RouteLine.*;

/** Redraws a line where it meets water: off the shore onto dry land, and straight and square across a river. */
final class RouteCrossings {
    private static final int APPROACH=24;

    private RouteCrossings() {}

    // A road that runs along a shore with its edge in the water keeps to the land beside it, instead of becoming a
    // bridge laid along the waterline. The parts of each wet stretch that have land close beside them are pushed
    // sideways onto it, and the push eases in and out along the road. Where the road really crosses, with water far
    // out to both sides, it is left alone.
    private static final int ASHORE=16, ASHORE_GAP=6, ASHORE_STRETCH=8;

    static List<Point> keepAshore(List<Point> chain,SearchGround land) {
        int n=chain.size();
        var runs=new ArrayList<int[]>();
        int k=0;
        while (k<n) {
            if (!land.water(chain.get(k).x(),chain.get(k).z())) { k++; continue; }
            int end=k;
            for (int next=k+1;next<n && next<=end+ASHORE_GAP;next++)
                if (land.water(chain.get(next).x(),chain.get(next).z())) end=next;
            runs.add(new int[]{k,end});
            k=end+1;
        }
        // From the far end back, so that a stretch already moved leaves the places of those before it as they were.
        var result=chain;
        for (int r=runs.size()-1;r>=0;r--) {
            var shifted=ashore(result,runs.get(r)[0],runs.get(r)[1],land);
            if (shifted!=null) result=shifted;
        }
        return result;
    }

    private static List<Point> ashore(List<Point> chain,int first,int last,SearchGround land) {
        int n=chain.size();
        if (first<4 || last>n-5) return null;
        // How far each point would move to reach land on either side, or -1 when there is none within reach. The
        // waterline is known to four blocks, so the road keeps that far in from where the land begins.
        int[][] off=new int[2][n];
        for (int s=0;s<2;s++) {
            Arrays.fill(off[s],-1);
            for (int i=first;i<=last;i++) {
                double[] normal=normal(chain,i,s==0?-1:1);
                Point p=chain.get(i);
                for (int d=0;d<=ASHORE && off[s][i]<0;d++) {
                    boolean dry=true;
                    for (int e=0;e<3 && dry;e++)
                        dry=!land.water((int)Math.round(p.x()+normal[0]*(d+e)),(int)Math.round(p.z()+normal[1]*(d+e)));
                    if (dry) off[s][i]=d+4;
                }
            }
        }
        // Each point leans to the nearer land. A stretch leaning the same way for at least ASHORE_STRETCH points
        // moves over; the rest, out where the road really crosses, stays put. The push eases in and out: a block
        // sideways for every two along.
        double[][] eased=new double[2][n];
        boolean moved=false;
        int i=first;
        while (i<=last) {
            int side=lean(off,i);
            if (side<0) { i++; continue; }
            int j=i;
            while (j+1<=last && lean(off,j+1)==side) j++;
            if (j-i+1>=ASHORE_STRETCH || i==first && j==last) {
                moved=true;
                for (int k=i;k<=j;k++) {
                    int spread=off[side][k]*2;
                    for (int m=Math.max(0,k-spread);m<=Math.min(n-1,k+spread);m++)
                        eased[side][m]=Math.max(eased[side][m],off[side][k]-Math.abs(m-k)/2.0);
                }
            }
            i=j+1;
        }
        if (!moved || eased[0][0]>0 || eased[1][0]>0 || eased[0][n-1]>0 || eased[1][n-1]>0) return null;
        int from=-1,to=-1;
        for (int k=0;k<n;k++) {
            if (eased[0][k]<=0 && eased[1][k]<=0) continue;
            if (from<0) from=k;
            to=k;
        }
        from=Math.max(0,from-1);
        to=Math.min(n-1,to+1);
        var points=new ArrayList<Point>();
        for (int k=from;;k+=Math.min(4,to-k)) {
            double[] normal=normal(chain,k,1);
            double shift=eased[1][k]-eased[0][k];
            Point p=chain.get(k);
            points.add(new Point((int)Math.round(p.x()+normal[0]*shift),(int)Math.round(p.z()+normal[1]*shift)));
            if (k==to) break;
        }
        var line=raster(points);
        if (overWater(line,land)*2>overWater(chain.subList(from,to+1),land)) return null;
        var out=new ArrayList<Point>(chain.subList(0,from));
        out.addAll(line);
        out.addAll(chain.subList(to+1,n));
        return out;
    }

    // The side (0 left, 1 right) with land nearer to point i, or -1 with none in reach.
    private static int lean(int[][] off,int i) {
        if (off[0][i]<0) return off[1][i]<0?-1:1;
        if (off[1][i]<0) return 0;
        return off[1][i]<off[0][i]?1:0;
    }

    // A bridge runs straight from bank to bank and a little beyond, so each crossing and its approaches are redrawn as
    // one straight line. That also keeps every crossing inside a single leg. A straight line is only taken when it keeps
    // the road over water no longer than the line found by the search: a road that skirts a shore and dips into the
    // water here and there would otherwise be redrawn as one long bridge running along the waterline.
    static List<Point> straightenCrossings(List<Point> chain,SearchGround land) {
        int n=chain.size();
        boolean[] wet=new boolean[n];
        for (int k=0;k<n;k++) {
            Point p=chain.get(k);
            wet[k]=(k%2==0 || k==n-1) && land.water(p.x(),p.z());
        }
        for (int k=1;k<n-1;k++) if (k%2==1 && wet[k-1] && wet[k+1]) wet[k]=true;
        var out=new ArrayList<Point>();
        int k=0;
        while (k<n) {
            if (!wet[k]) { out.add(chain.get(k)); k++; continue; }
            int end=k;
            while (end+1<n && wet[end+1]) end++;
            // A road meeting a river or a strait at a slant swings round to cross it square, as a builder would.
            var square=squareCrossing(chain,k,end,out,land);
            if (square!=null) {
                int keep=Math.max(0,out.size()-(k-square.from()));
                while (out.size()>keep) out.remove(out.size()-1);
                for (int s=out.isEmpty()?0:1;s<square.line().size();s++) out.add(square.line().get(s));
                k=square.to()+1;
                continue;
            }
            boolean straightened=false;
            for (int approach:new int[]{APPROACH,APPROACH*2/3,APPROACH/3,0}) {
                int from=Math.max(0,k-approach),to=Math.min(n-1,end+approach);
                int keep=Math.max(0,out.size()-(k-from));
                Point origin=keep>0?out.get(keep-1):chain.get(from);
                var straight=raster(List.of(origin,chain.get(to)));
                if (overWater(straight,land)>overWater(chain.subList(Math.max(0,from-1),to+1),land) || alongShore(straight,land)) continue;
                // Drop what was already laid past the start of the approach, then run straight to its far end.
                while (out.size()>keep) out.remove(out.size()-1);
                for (int s=out.isEmpty()?0:1;s<straight.size();s++) out.add(straight.get(s));
                k=to+1;
                straightened=true;
                break;
            }
            if (straightened) continue;
            for (int s=k;s<=end;s++) out.add(chain.get(s));
            k=end+1;
        }
        return out;
    }

    // A bridge that still runs along a shore, or crosses water at so long a slant that it is far longer than the
    // water is wide, is no crossing anyone would build: the link is given up, as one across a lake would be.
    static String slantingCrossing(List<Point> chain,SearchGround land) {
        int n=chain.size(),k=0;
        while (k<n) {
            if (!land.water(chain.get(k).x(),chain.get(k).z())) { k++; continue; }
            int end=k;
            for (int next=k+1;next<n && next<=end+4;next++) if (land.water(chain.get(next).x(),chain.get(next).z())) end=next;
            int length=end-k+1;
            if (length>=12) {
                if (alongShore(chain.subList(Math.max(0,k-2),Math.min(n,end+3)),land)) return "bridge along a shore";
                Point middle=chain.get((k+end)/2);
                int narrowest=Integer.MAX_VALUE;
                for (int step=0;step<12;step++) {
                    double angle=Math.PI*step/12;
                    int fore=waterTo(middle,Math.cos(angle),Math.sin(angle),land),back=waterTo(middle,-Math.cos(angle),-Math.sin(angle),land);
                    if (fore>=0 && back>=0) narrowest=Math.min(narrowest,fore+back);
                }
                if (narrowest<Integer.MAX_VALUE && length>narrowest*1.8+6) return "slanting crossing "+length+" over "+narrowest;
            }
            k=end+1;
        }
        return null;
    }

    private record Square(int from,int to,List<Point> line) {}
    private static final int BANK=8, SQUARE_REACH=64, WIDEST=96;

    /**
     * The crossing of the wet run chain[first..last] redrawn across the water at a much shorter width, through the
     * middle of the crossing, with a straight run onto dry land on either bank and dry connecting stretches back to
     * the line on both sides. Null when the line already crosses about as short as it can, or when no dry way round
     * to a shorter crossing exists.
     */
    private static Square squareCrossing(List<Point> chain,int first,int last,List<Point> laid,SearchGround land) {
        int n=chain.size();
        if (first==0 || last>=n-1) return null;
        Point middle=chain.get((first+last)/2);
        if (!land.water(middle.x(),middle.z())) return null;
        int along=overWater(raster(List.of(chain.get(first-1),chain.get(last+1))),land);
        // Every direction across that is clearly shorter than the line's own crossing, the one nearest the line's
        // heading first: a road swings no further round than it must.
        Point before=chain.get(first-1),after=chain.get(last+1);
        double heading=Math.atan2(after.z()-before.z(),after.x()-before.x());
        var options=new ArrayList<double[]>();
        for (int step=0;step<12;step++) {
            double angle=Math.PI*step/12;
            int fore=waterTo(middle,Math.cos(angle),Math.sin(angle),land),back=waterTo(middle,-Math.cos(angle),-Math.sin(angle),land);
            if (fore<0 || back<0 || fore+back+4>along*0.7) continue;
            double turn=Math.abs(Math.IEEEremainder(angle-heading,Math.PI));
            options.add(new double[]{turn,angle,back,fore});
        }
        options.sort((p,q)->Double.compare(p[0],q[0]));
        for (double[] option:options) {
            var square=squareAt(chain,first,last,laid,land,middle,option[1],(int)option[2],(int)option[3]);
            if (square!=null) return square;
        }
        return null;
    }

    private static Square squareAt(List<Point> chain,int first,int last,List<Point> laid,SearchGround land,
                                   Point middle,double angle,int back,int fore) {
        int n=chain.size();
        double ux=Math.cos(angle),uz=Math.sin(angle);
        int from=-1,to=-1;
        Point bankA=null,bankB=null;
        // The road leaves its line on dry ground and rejoins it beyond the far bank, at least an approach away. A
        // connecting stretch that runs along the shore may brush a block or two of water at the edge.
        for (int bank:new int[]{BANK,BANK*3/2,BANK*2}) {
            Point a=new Point((int)Math.round(middle.x()-ux*(back+bank)),(int)Math.round(middle.z()-uz*(back+bank)));
            Point b=new Point((int)Math.round(middle.x()+ux*(fore+bank)),(int)Math.round(middle.z()+uz*(fore+bank)));
            Point before=chain.get(first-1);
            if (Math.hypot(b.x()-before.x(),b.z()-before.z())<Math.hypot(a.x()-before.x(),a.z()-before.z())) { Point swap=a; a=b; b=swap; }
            if (land.water(a.x(),a.z()) || land.water(b.x(),b.z())) continue;
            int f=-1,g=-1;
            int earliest=Math.max(0,first-SQUARE_REACH),latest=Math.min(n-1,last+SQUARE_REACH);
            // Neither turn, off the line onto the approach and from the approach onto the bridge, may be sharper than
            // a road would take at a walk.
            for (int i=Math.max(0,first-APPROACH);i>=earliest && f<0;i--) {
                Point at=chain.get(i),behind=chain.get(Math.max(0,i-8));
                if (!land.water(at.x(),at.z()) && gentle(behind,at,a) && gentle(at,a,b)
                        && overWater(raster(List.of(at,a)),land)<=2) f=i;
            }
            for (int j=Math.min(n-1,last+APPROACH);j<=latest && g<0;j++) {
                Point at=chain.get(j),ahead=chain.get(Math.min(n-1,j+8));
                if (!land.water(at.x(),at.z()) && gentle(a,b,at) && gentle(b,at,ahead)
                        && overWater(raster(List.of(b,at)),land)<=2) g=j;
            }
            if (f>=0 && g>=0) { from=f; to=g; bankA=a; bankB=b; break; }
        }
        if (from<0 || to<0 || from<first-laid.size()) return null;
        var line=raster(List.of(chain.get(from),bankA,bankB,chain.get(to)));
        int before=overWater(chain.subList(from,to+1),land);
        if (overWater(line,land)>before*0.7 || line.size()>(to-from+1)*1.5 || alongShore(line,land)) return null;
        return new Square(from,to,line);
    }

    // The turn at q, coming from p and going on to r, is no sharper than fifty degrees.
    private static boolean gentle(Point p,Point q,Point r) {
        double ax=q.x()-p.x(),az=q.z()-p.z(),bx=r.x()-q.x(),bz=r.z()-q.z();
        double la=Math.hypot(ax,az),lb=Math.hypot(bx,bz);
        if (la<1 || lb<1) return true;
        return (ax*bx+az*bz)/(la*lb)>=Math.cos(Math.toRadians(50));
    }

    // Blocks of water from a point along a direction until dry ground, or -1 when no bank comes within reach.
    private static int waterTo(Point from,double dx,double dz,SearchGround land) {
        int dry=0;
        for (int d=0;d<=WIDEST;d++) {
            int x=(int)Math.round(from.x()+dx*d),z=(int)Math.round(from.z()+dz*d);
            if (land.water(x,z)) dry=0;
            else if (++dry==3) return d-2;
        }
        return -1;
    }

    // Whether a line runs along a shore over the water: most of its wet blocks have dry ground just off one side.
    private static boolean alongShore(List<Point> line,SearchGround land) {
        int wet=0,oneSided=0;
        for (int k=0;k<line.size();k+=2) {
            Point p=line.get(k);
            if (!land.water(p.x(),p.z())) continue;
            wet++;
            double[] side=normal(line,k,1);
            boolean right=land.water((int)Math.round(p.x()+side[0]*6),(int)Math.round(p.z()+side[1]*6));
            boolean left=land.water((int)Math.round(p.x()-side[0]*6),(int)Math.round(p.z()-side[1]*6));
            if (right!=left) oneSided++;
        }
        return wet>=6 && oneSided*5>=wet*3;
    }
}
