package com.css.challenge.kitchen;

import com.css.challenge.client.Action;

public enum StorageLocation {
  HEATER(Action.HEATER, Temperature.HOT),
  COOLER(Action.COOLER, Temperature.COLD),
  SHELF(Action.SHELF, Temperature.ROOM);

  private final String target;
  private final Temperature temperature;

  StorageLocation(String target, Temperature temperature) {
    this.target = target;
    this.temperature = temperature;
  }

  public String target() {
    return target;
  }

  public Temperature temperature() {
    return temperature;
  }
}
