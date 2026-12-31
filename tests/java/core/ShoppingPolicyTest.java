package com.amoah.homehq.shopping;

import java.util.List;

public final class ShoppingPolicyTest {
  public static void main(String[] arguments) {
    newEntriesUseTheUsualPreferredStore();
    duplicateUsualAddsIncreaseQuantityAndKeepCurrentStore();
    quantityOverflowIsAnExpectedTypedFailure();
    usualUpdatesNormalizeInputAndKeepFieldsTogether();
    snapshotsOwnImmutableCollections();
  }

  private static void newEntriesUseTheUsualPreferredStore() {
    ShoppingPolicy.AddItemPlan plan = ShoppingPolicy.planAddItem(null, 2, null, "whole-foods").value;
    equal(2, plan.quantity());
    equal("whole-foods", plan.storeId());
  }

  private static void duplicateUsualAddsIncreaseQuantityAndKeepCurrentStore() {
    ShoppingPolicy.AddItemPlan plan = ShoppingPolicy.planAddItem(3, 1, "current-store", "preferred-store").value;
    equal(4, plan.quantity());
    equal("current-store", plan.storeId());
  }

  private static void quantityOverflowIsAnExpectedTypedFailure() {
    require(!ShoppingPolicy.planAddItem(999, 1, null, null).isOk(), "quantity overflow must be rejected");
    require(!ShoppingPolicy.planAddItem(null, 0, null, null).isOk(), "zero additions must be rejected");
  }

  private static void usualUpdatesNormalizeInputAndKeepFieldsTogether() {
    ShoppingPolicy.UsualUpdate update = ShoppingPolicy.validateUsualUpdate(
        "usual-1", "  Croissants ", " Bakery ", " store-1 ").value;
    equal("Croissants", update.name());
    equal("Bakery", update.category());
    equal("store-1", update.preferredStoreId());
    require(!ShoppingPolicy.validateUsualUpdate(" ", "Croissants", "Bakery", null).isOk(),
        "missing usual id must be rejected");
  }

  private static void snapshotsOwnImmutableCollections() {
    ShoppingPolicy.Snapshot snapshot = new ShoppingPolicy.Snapshot(
        List.of(), List.of(), List.of(), List.of());
    try {
      snapshot.items().add(new ShoppingPolicy.Item("id", "Milk", "Dairy", 1, null));
      throw new AssertionError("snapshot item list must be immutable");
    } catch (UnsupportedOperationException expected) {
      equal(0, snapshot.items().size());
    }
  }

  private static void require(boolean actual, String message) {
    if (!actual) throw new AssertionError(message);
  }

  private static void equal(Object expected, Object actual) {
    if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + " but got " + actual);
  }
}
