package dev.fourwinds.roads.client;

/**
 * How one waypost moves when somebody walks or jumps into it with their head. The plaque is a pendulum hung from
 * the arm: a head pushes it aside, and it swings back and dies down. The arm is stiff and only shivers.
 *
 * Lengths are in blocks and time is in seconds. Positions are given in the arm's own frame: x runs along the arm
 * from the corner of the sign block, y up, and z to the right of somebody looking along the arm.
 * The numbers match tools/draw_waypost.py.
 */
public final class WaypostSway {
    /** A head in the arm's frame: the middle of it a tick ago and now, and half its width. */
    public static final class Head {
        final double x0, y0, z0, x1, y1, z1, radius;

        public Head(double x0, double y0, double z0, double x1, double y1, double z1, double radius) {
            this.x0 = x0;
            this.y0 = y0;
            this.z0 = z0;
            this.x1 = x1;
            this.y1 = y1;
            this.z1 = z1;
            this.radius = radius;
        }
    }

    /** The plaque's hinge, under the arm. */
    public static final float HINGE = 15 / 16f;
    /** The middle of the plaque along the arm. */
    public static final float PLAQUE = 20.5f / 16f;

    private static final int STEPS = 5;
    private static final double TICK = 0.05, DT = TICK / STEPS;
    // Extent of the plaque: along the arm, and down from the hinge.
    private static final double LEFT = 13 / 16.0, RIGHT = 28 / 16.0, NEAR = 2 / 16.0, FAR = 9 / 16.0, THICK = 1 / 16.0;
    private static final double LIMIT = 1.3;
    // A pendulum this long swings about once a second.
    private static final double SWING = 40, SWING_DRAG = 1, ROCK = 70, ROCK_DRAG = 1.6, TWIST = 55, TWIST_DRAG = 1.4;
    private static final double ARM = 900, ARM_DRAG = 5, ARM_LIMIT = 0.07;

    private final double armLeft, armRight, armBottom, armTop;
    private final boolean hung;

    /** Plaque: {@code swing} across the arm, {@code rock} along it, {@code twist} about its middle. Arm: {@code yaw}, {@code pitch}. */
    private double swing, rock, twist, yaw, pitch;
    private double swingSpeed, rockSpeed, twistSpeed, yawSpeed, pitchSpeed;
    private double lastSwing, lastRock, lastTwist, lastYaw, lastPitch;
    private double knock;
    private boolean armTouched, armWasTouched, plaqueTouched, plaqueWasTouched;
    private boolean still = true;

    private WaypostSway(double left, double right, double bottom, double top, boolean hung) {
        this.armLeft = left / 16;
        this.armRight = right / 16;
        this.armBottom = bottom / 16;
        this.armTop = top / 16;
        this.hung = hung;
    }

    /** The long arm with a plaque hanging from it. */
    public static WaypostSway village() { return new WaypostSway(10, 30, 16, 22, true); }

    /** One arm of a crossroads waypost, whose middle is this many sixteenths up. */
    public static WaypostSway finger(double middle) { return new WaypostSway(10, 29, middle - 2.5, middle + 2.5, false); }

    /** True while nothing moves, so that a waypost nobody touches costs nothing. */
    public boolean still() { return still; }

    public float swing(float partial) { return between(lastSwing, swing, partial); }
    public float rock(float partial) { return between(lastRock, rock, partial); }
    public float twist(float partial) { return between(lastTwist, twist, partial); }
    public float yaw(float partial) { return between(lastYaw, yaw, partial); }
    public float pitch(float partial) { return between(lastPitch, pitch, partial); }

    private static float between(double a, double b, float partial) { return (float)(a + (b - a) * partial); }

    /** Moves everything on by one game tick. Returns the speed of the hardest fresh knock, in blocks a second. */
    public double tick(Iterable<Head> heads) {
        lastSwing = swing;
        lastRock = rock;
        lastTwist = twist;
        lastYaw = yaw;
        lastPitch = pitch;
        knock = 0;
        armTouched = plaqueTouched = false;
        for (int step = 0; step < STEPS; step++) {
            move();
            double before = step / (double)STEPS, now = (step + 1) / (double)STEPS;
            for (Head head : heads) {
                if (hung) pushPlaque(head, before, now);
                knockArm(head, now);
            }
        }
        armWasTouched = armTouched;
        plaqueWasTouched = plaqueTouched;
        double energy = swing * swing + rock * rock + twist * twist + yaw * yaw + pitch * pitch
                + 0.02 * (swingSpeed * swingSpeed + rockSpeed * rockSpeed + twistSpeed * twistSpeed + yawSpeed * yawSpeed + pitchSpeed * pitchSpeed);
        still = energy < 1e-5 && lastSwing * lastSwing < 1e-5;
        if (still) {
            swing = rock = twist = yaw = pitch = 0;
            swingSpeed = rockSpeed = twistSpeed = yawSpeed = pitchSpeed = 0;
        }
        return knock;
    }

    private void move() {
        double yawPull = -ARM * yaw - ARM_DRAG * yawSpeed;
        yawSpeed += yawPull * DT;
        yaw = clamp(yaw + yawSpeed * DT, ARM_LIMIT);
        double pitchPull = -ARM * pitch - ARM_DRAG * pitchSpeed;
        pitchSpeed += pitchPull * DT;
        pitch = clamp(pitch + pitchSpeed * DT, ARM_LIMIT);
        if (!hung) return;
        // The arm shakes the hinge, and the plaque lags behind it.
        double shake = clamp(yawPull, 60) * 0.8;
        swingSpeed += (-SWING * Math.sin(swing) - SWING_DRAG * swingSpeed + shake * Math.cos(swing)) * DT;
        swing += swingSpeed * DT;
        if (Math.abs(swing) > LIMIT) {
            // The plaque knocks against the arm above it.
            swing = clamp(swing, LIMIT);
            swingSpeed *= -0.25;
        }
        rockSpeed += (-ROCK * Math.sin(rock) - ROCK_DRAG * rockSpeed) * DT;
        rock = clamp(rock + rockSpeed * DT, 0.16);
        twistSpeed += (-TWIST * twist - TWIST_DRAG * twistSpeed) * DT;
        twist = clamp(twist + twistSpeed * DT, 0.3);
    }

    private static double clamp(double value, double limit) { return Math.max(-limit, Math.min(limit, value)); }

    private static double clamp(double value, double low, double high) { return Math.max(low, Math.min(high, value)); }

    private void pushPlaque(Head head, double before, double now) {
        double x = head.x0 + (head.x1 - head.x0) * now;
        double along = clamp(x, LEFT, RIGHT);
        if (Math.abs(x - along) > head.radius) return;
        double y = head.y0 + (head.y1 - head.y0) * now - HINGE, z = head.z0 + (head.z1 - head.z0) * now - 0.5;
        double cos = Math.cos(swing), sin = Math.sin(swing);
        // How far down the plaque the head is, and how far out from it.
        double down = -y * cos + z * sin, out = z * cos + y * sin;
        double spot = clamp(down, NEAR, FAR);
        double reach = head.radius + THICK;
        double apart = Math.sqrt(out * out + (down - spot) * (down - spot) + (x - along) * (x - along));
        if (apart >= reach) return;
        plaqueTouched = true;
        double oldY = head.y0 + (head.y1 - head.y0) * before - HINGE, oldZ = head.z0 + (head.z1 - head.z0) * before - 0.5;
        // The side the head came from decides which way the plaque gives.
        double oldOut = oldZ * cos + oldY * sin;
        double side = Math.abs(oldOut) > 1e-4 ? Math.signum(oldOut) : out >= 0 ? 1 : -1;
        double lever = Math.max(spot, 0.25);
        double headSpeed = ((head.y1 - head.y0) * sin + (head.z1 - head.z0) * cos) / TICK;
        double closing = side * (lever * swingSpeed - headSpeed);
        double hold = Math.abs(out) < 0.02 && Math.abs(x - along) > 0.01 ? 0 : (reach - apart) / lever;
        swing = clamp(swing - side * Math.min(hold, 0.12), LIMIT);
        double speedAlong = (head.x1 - head.x0) / TICK;
        if (closing > 0 && hold > 0) {
            if (!plaqueWasTouched) knock = Math.max(knock, closing);
            swingSpeed -= side * closing * 1.25 / lever;
            double off = clamp(x - PLAQUE, -0.5, 0.5);
            twistSpeed += side * closing * off * 3;
        }
        // Rubbing against the head steadies the plaque.
        twistSpeed -= twistSpeed * 8 * DT;
        rockSpeed -= rockSpeed * 8 * DT;
        // A head moving along the arm drags the plaque with it.
        if (speedAlong != 0) rockSpeed += (speedAlong / lever * 0.25 - rockSpeed) * Math.min(1, 8 * DT);
        if (!plaqueWasTouched && Math.abs(x - along) > 0.01) knock = Math.max(knock, Math.abs(speedAlong) * 0.5);
    }

    private void knockArm(Head head, double now) {
        double x = head.x0 + (head.x1 - head.x0) * now, y = head.y0 + (head.y1 - head.y0) * now, z = head.z0 + (head.z1 - head.z0) * now - 0.5;
        double nearX = clamp(x, armLeft, armRight), nearY = clamp(y, armBottom, armTop), nearZ = clamp(z, -THICK, THICK);
        double dx = x - nearX, dy = y - nearY, dz = z - nearZ;
        if (dx * dx + dy * dy + dz * dz >= head.radius * head.radius) return;
        armTouched = true;
        if (armWasTouched) return;
        armWasTouched = true;
        double lever = Math.max(0.4, nearX - 0.5);
        double upward = (head.y1 - head.y0) / TICK, sideways = (head.z1 - head.z0) / TICK;
        if (dy < 0 && upward > 0) {
            pitchSpeed += clamp(upward * 0.28 / lever, 2);
            rockSpeed += clamp(upward * 0.2, 1.2);
            knock = Math.max(knock, upward);
        }
        if (Math.abs(sideways) > 0.3) {
            yawSpeed -= clamp(sideways * 0.35 / lever, 2);
            knock = Math.max(knock, Math.abs(sideways));
        }
    }
}
