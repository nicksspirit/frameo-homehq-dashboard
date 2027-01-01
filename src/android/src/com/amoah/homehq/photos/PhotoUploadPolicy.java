package com.amoah.homehq.photos;

public final class PhotoUploadPolicy {
  public static final int MAX_BATCH_FILES = 10;
  public static final long MAX_IMAGE_BYTES = 20L * 1024 * 1024;
  public static final long SESSION_MILLIS = 10L * 60 * 1000;

  private PhotoUploadPolicy() { }

  public static boolean acceptsBatchSize(int count) {
    return count > 0 && count <= MAX_BATCH_FILES;
  }

  public static boolean acceptsImageBytes(long bytes) {
    return bytes > 0 && bytes <= MAX_IMAGE_BYTES;
  }

  public static boolean supportsImageMime(String mime) {
    return "image/jpeg".equals(mime) || "image/png".equals(mime);
  }
}
