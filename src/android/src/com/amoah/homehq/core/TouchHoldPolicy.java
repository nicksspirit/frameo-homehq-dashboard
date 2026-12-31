package com.amoah.homehq.core;

public final class TouchHoldPolicy {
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

  public boolean pointerDown(int count, int firstId, float firstX, float firstY,
      int secondId, float secondX, float secondY, long now) {
    if (count != 2) {
      cancel();
      return false;
    }
    pointerIds[0] = firstId;
    pointerIds[1] = secondId;
    startX[0] = firstX;
    startY[0] = firstY;
    startX[1] = secondX;
    startY[1] = secondY;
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
