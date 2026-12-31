package com.amoah.homehq.photos;

public final class PhotoPolicy {
  public enum FavouriteDecision { APPLY, INVALID_ID, LIMIT_REACHED }

  private PhotoPolicy() { }

  public static boolean isValidId(String id) {
    return id != null && id.matches("[a-f0-9]{64}");
  }

  public static boolean shouldImport(boolean hasDeletionRecord) {
    return !hasDeletionRecord;
  }

  public static FavouriteDecision favouriteDecision(String id, boolean favourite,
      int otherFavouriteCount, int limit) {
    if (!isValidId(id)) return FavouriteDecision.INVALID_ID;
    if (favourite && otherFavouriteCount >= limit) return FavouriteDecision.LIMIT_REACHED;
    return FavouriteDecision.APPLY;
  }
}
