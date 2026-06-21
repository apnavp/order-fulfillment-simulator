package com.css.challenge.kitchen;

import java.util.Locale;

public enum Temperature {
  HOT,
  COLD,
  ROOM;

  public static Temperature fromString(String value) {
    switch (value == null ? "" : value.toLowerCase(Locale.ROOT)) {
      case "hot":
        return HOT;
      case "cold":
        return COLD;
      case "room":
        return ROOM;
      default:
        throw new IllegalArgumentException("Unknown temperature: " + value);
    }
  }
}
