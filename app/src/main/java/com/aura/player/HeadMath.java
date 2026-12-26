package com.aura.player;

/** Head pose maths with no Android dependency (tested on the host). Quaternions are {w, x, y, z}. */
final class HeadMath {
    private HeadMath() {
    }

    /** A head-tracker sample is a rotation vector: axis times angle, in radians. */
    static double[] quat(double x, double y, double z) {
        double a = Math.sqrt(x * x + y * y + z * z);
        double k = a < 1e-9 ? 0.5 : Math.sin(a / 2) / a;
        return new double[]{Math.cos(a / 2), x * k, y * k, z * k};
    }

    /** Yaw of q relative to the recentre pose q0, about the head's up (Z) axis. Positive = turned right. */
    static float yaw(double[] q0, double[] q) {
        double w = q0[0] * q[0] + q0[1] * q[1] + q0[2] * q[2] + q0[3] * q[3];
        double x = q0[0] * q[1] - q0[1] * q[0] - q0[2] * q[3] + q0[3] * q[2];
        double y = q0[0] * q[2] + q0[1] * q[3] - q0[2] * q[0] - q0[3] * q[1];
        double z = q0[0] * q[3] - q0[1] * q[2] + q0[2] * q[1] - q0[3] * q[0];
        return (float) -Math.atan2(2 * (w * z + x * y), 1 - 2 * (y * y + z * z));
    }
}
