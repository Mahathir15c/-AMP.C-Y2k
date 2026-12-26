package com.aura.player;

public class HeadMathTest {
    static void near(float got, double want) {
        if (Math.abs(got - want) > 1e-5) throw new AssertionError(got + " != " + want);
    }

    public static void main(String[] args) {
        double[] id = HeadMath.quat(0, 0, 0);
        near(HeadMath.yaw(id, id), 0);
        near(HeadMath.yaw(id, HeadMath.quat(0, 0, 0.5)), -0.5);    // turn left
        near(HeadMath.yaw(id, HeadMath.quat(0, 0, -0.5)), 0.5);    // turn right
        near(HeadMath.yaw(HeadMath.quat(0, 0, 1.0), HeadMath.quat(0, 0, 0.7)), 0.3);
        near(HeadMath.yaw(HeadMath.quat(0.4, -0.2, 0.9), HeadMath.quat(0.4, -0.2, 0.9)), 0);   // any reference pose
        System.out.println("ALL HEAD MATH TESTS PASSED");
    }
}
