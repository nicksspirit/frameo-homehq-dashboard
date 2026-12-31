package com.amoah.homehq.todo;

public final class TodoFailure extends RuntimeException {
  public final int statusCode;
  public final String code;

  public TodoFailure(int statusCode, String code) {
    super(code);
    this.statusCode = statusCode;
    this.code = code;
  }
}
