package com.amoah.homehq.core;

public final class TouchHoldPolicy {
  public record TouchPointer(int id, float x, float y) { }

  public record TwoFingerTouch(int count, TouchPointer first, TouchPointer second) { }

  private final float movementSlop;
  private final long holdMillis;
  private final int[] pointerIds = new int[2];
  private final float[] startX = new float[2];
  private final float[] startY = new float[2];
  private long startedAt;
  private boolean armed;

  public TouchHoldPolicy(float movementSlop, long holdMillis) {
    if (movementSlop < 0 || holdMillis < 0) throw new IllegalArgumentException("Invalid hold bounds");
    this.movementSlop = movementSlop;
    this.holdMillis = holdMillis;
  }

  public boolean pointerDown(TwoFingerTouch touch, long now) {
    if (touch.count() != 2) {
      cancel();
      return false;
    }
    pointerIds[0] = touch.first().id();
    pointerIds[1] = touch.second().id();
    startX[0] = touch.first().x();
    startY[0] = touch.first().y();
    startX[1] = touch.second().x();
    startY[1] = touch.second().y();
    startedAt = now;
    armed = true;
    return true;
  }

  public boolean move(int[] ids, float[] xs, float[] ys) {
    if (!armed) return false;
    if (ids.length != 2 || xs.length != 2 || ys.length != 2) {
      cancel();
      return false;
    }
    for (int tracked = 0; tracked < pointerIds.length; tracked++) {
      int index = indexOf(ids, pointerIds[tracked]);
      if (index < 0 || Math.hypot(xs[index] - startX[tracked], ys[index] - startY[tracked]) > movementSlop) {
        cancel();
        return false;
      }
    }
    return true;
  }

  public boolean ready(long now) {
    return armed && now - startedAt >= holdMillis;
  }

  public boolean armed() {
    return armed;
  }

  public void cancel() {
    armed = false;
  }

  private static int indexOf(int[] ids, int id) {
    for (int index = 0; index < ids.length; index++) if (ids[index] == id) return index;
    return -1;
  }
}
