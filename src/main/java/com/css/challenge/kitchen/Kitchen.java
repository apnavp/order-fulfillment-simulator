package com.css.challenge.kitchen;

import com.css.challenge.client.Action;
import com.css.challenge.client.Order;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.NavigableSet;
import java.util.TreeSet;

/**
 * Thread-safe, real-time order storage for a delivery-only kitchen. Orders may be placed and
 * picked up concurrently from any thread; all state is guarded by a single lock. Shelf orders are
 * indexed by projected expiry, so move-candidate and discard-victim selection are O(log n).
 */
public class Kitchen {
  public static final int HEATER_CAPACITY = 6;
  public static final int COOLER_CAPACITY = 6;
  public static final int SHELF_CAPACITY = 12;

  private static final Comparator<StoredOrder> BY_EXPIRY =
      Comparator.comparingLong(StoredOrder::expiresAtMicros).thenComparingLong(StoredOrder::seq);

  private final Clock clock;
  private final Ledger ledger;
  private final int heaterCapacity;
  private final int coolerCapacity;
  private final int shelfCapacity;

  private final Object lock = new Object();
  private final Map<String, StoredOrder> ordersById = new HashMap<>();
  // shelf orders by projected expiry, head = next discard victim
  private final NavigableSet<StoredOrder> shelf = new TreeSet<>(BY_EXPIRY);
  // hot/cold subsets of the shelf for move candidates
  private final Map<Temperature, NavigableSet<StoredOrder>> shelfByIdealTemp =
      new EnumMap<>(Temperature.class);
  private int heaterCount;
  private int coolerCount;
  private long nextSeq;

  public Kitchen(Clock clock, Ledger ledger) {
    this(clock, ledger, HEATER_CAPACITY, COOLER_CAPACITY, SHELF_CAPACITY);
  }

  public Kitchen(
      Clock clock, Ledger ledger, int heaterCapacity, int coolerCapacity, int shelfCapacity) {
    this.clock = clock;
    this.ledger = ledger;
    this.heaterCapacity = heaterCapacity;
    this.coolerCapacity = coolerCapacity;
    this.shelfCapacity = shelfCapacity;
    shelfByIdealTemp.put(Temperature.HOT, new TreeSet<>(BY_EXPIRY));
    shelfByIdealTemp.put(Temperature.COLD, new TreeSet<>(BY_EXPIRY));
  }

  /**
   * Cooks and stores a new order, making room on the shelf first if necessary. Throws
   * IllegalArgumentException on an unknown temperature or duplicate order id.
   */
  public void place(Order order) {
    Temperature ideal = Temperature.fromString(order.getTemp());
    synchronized (lock) {
      if (ordersById.containsKey(order.getId())) {
        throw new IllegalArgumentException("Duplicate order id: " + order.getId());
      }
      long now = nowMicros();

      StorageLocation destination;
      if (ideal == Temperature.HOT && heaterCount < heaterCapacity) {
        destination = StorageLocation.HEATER;
      } else if (ideal == Temperature.COLD && coolerCount < coolerCapacity) {
        destination = StorageLocation.COOLER;
      } else {
        if (shelf.size() >= shelfCapacity && !moveOneOffShelf(now)) {
          discardSoonestToExpire(now);
        }
        destination = StorageLocation.SHELF;
      }

      StoredOrder stored = new StoredOrder(order, ideal, nextSeq++, destination, now);
      ordersById.put(order.getId(), stored);
      addToLocation(stored);
      ledger.record(now, order, Action.PLACE, destination, "fresh " + order.getFreshness() + "s");
    }
  }

  /**
   * Removes the order with the given id: handed off if fresh, discarded if past its freshness
   * duration. No-op if the order is not present.
   */
  public PickupResult pickup(String orderId) {
    synchronized (lock) {
      StoredOrder stored = ordersById.remove(orderId);
      if (stored == null) {
        return PickupResult.NOT_FOUND;
      }
      long now = nowMicros();
      removeFromLocation(stored);
      stored.syncFreshness(now);
      if (stored.isExpired()) {
        ledger.record(now, stored.order(), Action.DISCARD, stored.location(), "expired at pickup");
        return PickupResult.DISCARDED_EXPIRED;
      }
      ledger.record(now, stored.order(), Action.PICKUP, stored.location(), "");
      return PickupResult.PICKED_UP;
    }
  }

  // move one hot/cold order back to its unit if there's room. Pick the one closest to expiry,
  // it gains the most from going back to 1x decay. caller holds the lock
  private boolean moveOneOffShelf(long now) {
    StoredOrder candidate = null;
    StorageLocation target = null;
    if (heaterCount < heaterCapacity) {
      StoredOrder hot = firstOrNull(shelfByIdealTemp.get(Temperature.HOT));
      if (hot != null) {
        candidate = hot;
        target = StorageLocation.HEATER;
      }
    }
    if (coolerCount < coolerCapacity) {
      StoredOrder cold = firstOrNull(shelfByIdealTemp.get(Temperature.COLD));
      if (cold != null && (candidate == null || BY_EXPIRY.compare(cold, candidate) < 0)) {
        candidate = cold;
        target = StorageLocation.COOLER;
      }
    }
    if (candidate == null) {
      return false;
    }
    removeFromLocation(candidate);
    candidate.relocate(target, now); // not in any sorted set here, safe to mutate
    addToLocation(candidate);
    ledger.record(now, candidate.order(), Action.MOVE, target, "making room on shelf");
    return true;
  }

  private void discardSoonestToExpire(long now) {
    StoredOrder victim = shelf.first();
    removeFromLocation(victim);
    ordersById.remove(victim.order().getId());
    ledger.record(
        now, victim.order(), Action.DISCARD, StorageLocation.SHELF, "shelf full, soonest expiry");
  }

  private void addToLocation(StoredOrder stored) {
    switch (stored.location()) {
      case HEATER:
        heaterCount++;
        break;
      case COOLER:
        coolerCount++;
        break;
      case SHELF:
        shelf.add(stored);
        if (stored.ideal() != Temperature.ROOM) {
          shelfByIdealTemp.get(stored.ideal()).add(stored);
        }
        break;
    }
  }

  private void removeFromLocation(StoredOrder stored) {
    switch (stored.location()) {
      case HEATER:
        heaterCount--;
        break;
      case COOLER:
        coolerCount--;
        break;
      case SHELF:
        shelf.remove(stored);
        if (stored.ideal() != Temperature.ROOM) {
          shelfByIdealTemp.get(stored.ideal()).remove(stored);
        }
        break;
    }
  }

  private static StoredOrder firstOrNull(NavigableSet<StoredOrder> set) {
    return set.isEmpty() ? null : set.first();
  }

  private long nowMicros() {
    return ChronoUnit.MICROS.between(Instant.EPOCH, clock.instant());
  }
}
