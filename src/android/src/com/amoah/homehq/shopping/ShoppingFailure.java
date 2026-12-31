package com.amoah.homehq.shopping;

public final class ShoppingFailure extends RuntimeException {
  public final int statusCode;
  public final String code;

  public ShoppingFailure(int statusCode, String code) {
    super(code);
    this.statusCode = statusCode;
    this.code = code;
  }
}
