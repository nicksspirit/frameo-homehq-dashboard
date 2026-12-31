package com.amoah.homehq.shopping;

import com.amoah.homehq.core.Result;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class ShoppingPolicy {
  public enum Error { INVALID_NAME, INVALID_CATEGORY, INVALID_QUANTITY, INVALID_STORE, INVALID_ID }

  public record Item(String id, String name, String category, int quantity, String storeId) { }
  public record Store(String id, String name) { }
  public record Usual(String id, String name, String category, String preferredStoreId) { }
  public record Entry(String name, String category, int quantity, String storeId) { }
  public record CatalogItem(String id, String name, String category) { }
  public record UsualUpdate(String id, String name, String category, String preferredStoreId) { }
  public record AddItemPlan(int quantity, String storeId) { }
  public record Snapshot(List<Item> items, List<CatalogItem> recyclable, List<Store> stores, List<Usual> usuals) {
    public Snapshot {
      items = Collections.unmodifiableList(new ArrayList<>(items));
      recyclable = Collections.unmodifiableList(new ArrayList<>(recyclable));
      stores = Collections.unmodifiableList(new ArrayList<>(stores));
      usuals = Collections.unmodifiableList(new ArrayList<>(usuals));
    }
  }

  private ShoppingPolicy() { }

  public static Result<Entry, Error> validateEntry(String name, String category, int quantity, String storeId) {
    Result<String, Error> validName = validateName(name);
    if (!validName.isOk()) return Result.err(validName.error);
    Result<String, Error> validCategory = validateCategory(category);
    if (!validCategory.isOk()) return Result.err(validCategory.error);
    if (quantity < 1 || quantity > 999) return Result.err(Error.INVALID_QUANTITY);
    if (storeId != null && storeId.trim().isEmpty()) return Result.err(Error.INVALID_STORE);
    return Result.ok(new Entry(validName.value, validCategory.value, quantity,
        storeId == null ? null : storeId.trim()));
  }

  public static Result<String, Error> validateName(String name) {
    if (name == null || name.trim().isEmpty() || name.trim().length() > 100) {
      return Result.err(Error.INVALID_NAME);
    }
    return Result.ok(name.trim());
  }

  public static Result<String, Error> validateCategory(String category) {
    if (category == null || category.trim().isEmpty() || category.trim().length() > 60) {
      return Result.err(Error.INVALID_CATEGORY);
    }
    return Result.ok(category.trim());
  }

  public static Result<Boolean, Error> validateId(String id) {
    return id == null || id.trim().isEmpty() ? Result.err(Error.INVALID_ID) : Result.ok(true);
  }

  public static Result<AddItemPlan, Error> planAddItem(
      Integer currentQuantity, int amount, String currentStoreId, String preferredStoreId) {
    if (amount < 1 || amount > 999) return Result.err(Error.INVALID_QUANTITY);
    if (currentQuantity == null) return Result.ok(new AddItemPlan(amount, preferredStoreId));
    if (currentQuantity < 1 || currentQuantity > 999 || currentQuantity > 999 - amount) {
      return Result.err(Error.INVALID_QUANTITY);
    }
    return Result.ok(new AddItemPlan(currentQuantity + amount, currentStoreId));
  }

  public static Result<UsualUpdate, Error> validateUsualUpdate(
      String id, String name, String category, String preferredStoreId) {
    Result<Boolean, Error> validId = validateId(id);
    if (!validId.isOk()) return Result.err(validId.error);
    Result<String, Error> validName = validateName(name);
    if (!validName.isOk()) return Result.err(validName.error);
    Result<String, Error> validCategory = validateCategory(category);
    if (!validCategory.isOk()) return Result.err(validCategory.error);
    if (preferredStoreId != null && preferredStoreId.trim().isEmpty()) {
      return Result.err(Error.INVALID_STORE);
    }
    return Result.ok(new UsualUpdate(id.trim(), validName.value, validCategory.value,
        preferredStoreId == null ? null : preferredStoreId.trim()));
  }

  public static String normalizedKey(String name, String category) {
    return name.trim().toLowerCase(Locale.ROOT) + "\u0000" + category.trim().toLowerCase(Locale.ROOT);
  }
}
