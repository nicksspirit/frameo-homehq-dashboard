package com.amoah.homehq.core;

public final class TouchHoldPolicyTest {
  public static void main(String[] args) {
    twoPointersMustStayStillForHoldDuration();
    liftingOrAddingPointerCancelsHold();
    moveRejectsAThirdPointer();
  }

  private static void twoPointersMustStayStillForHoldDuration() {
    TouchHoldPolicy policy = new TouchHoldPolicy(60, 1500);
    TouchHoldPolicy.TwoFingerTouch twoFingers = twoFingerTouch(4, 10, 10, 9, 30, 30);
    check(policy.pointerDown(twoFingers, 100), "two pointers arm hold");
    check(!policy.ready(1599), "hold does not fire early");
    check(policy.move(new int[] {9, 4}, new float[] {31, 14}, new float[] {30, 10}),
        "pointer order does not affect tracking");
    check(policy.ready(1600), "hold fires at configured duration");
    check(!policy.move(new int[] {4, 9}, new float[] {71, 30}, new float[] {10, 30}),
        "movement beyond slop cancels hold");
    check(!policy.ready(2000), "cancelled hold cannot fire");
  }

  private static void liftingOrAddingPointerCancelsHold() {
    TouchHoldPolicy lifted = new TouchHoldPolicy(60, 1500);
    lifted.pointerDown(twoFingerTouch(1, 0, 0, 2, 10, 10), 0);
    check(!lifted.move(new int[] {1}, new float[] {0}, new float[] {0}),
        "lifting a tracked pointer cancels hold");
    TouchHoldPolicy third = new TouchHoldPolicy(60, 1500);
    third.pointerDown(twoFingerTouch(1, 0, 0, 2, 10, 10), 0);
    TouchHoldPolicy.TwoFingerTouch threeFingers = new TouchHoldPolicy.TwoFingerTouch(3,
        new TouchHoldPolicy.TouchPointer(1, 0, 0),
        new TouchHoldPolicy.TouchPointer(2, 10, 10));
    check(!third.pointerDown(threeFingers, 100),
        "third pointer cancels hold");
  }

  private static void moveRejectsAThirdPointer() {
    TouchHoldPolicy policy = new TouchHoldPolicy(60, 1500);
    check(policy.pointerDown(twoFingerTouch(4, 10, 10, 9, 30, 30), 100),
        "two pointers arm hold");
    check(!policy.move(new int[] {4, 9, 12}, new float[] {10, 30, 40}, new float[] {10, 30, 40}),
        "third pointer cancels hold");
  }

  private static TouchHoldPolicy.TwoFingerTouch twoFingerTouch(int firstId, float firstX,
      float firstY, int secondId, float secondX, float secondY) {
    return new TouchHoldPolicy.TwoFingerTouch(2,
        new TouchHoldPolicy.TouchPointer(firstId, firstX, firstY),
        new TouchHoldPolicy.TouchPointer(secondId, secondX, secondY));
  }

  private static void check(boolean condition, String message) {
    if (!condition) throw new AssertionError(message);
  }
}
