package com.amoah.homehq.core;

public final class Result<T, E> {
  public final T value;
  public final E error;

  private Result(T value, E error) {
    this.value = value;
    this.error = error;
  }

  public static <T, E> Result<T, E> ok(T value) {
    if (value == null) throw new IllegalArgumentException("Successful result needs a value");
    return new Result<>(value, null);
  }

  public static <T, E> Result<T, E> err(E error) {
    if (error == null) throw new IllegalArgumentException("Failed result needs an error");
    return new Result<>(null, error);
  }

  public boolean isOk() {
    return error == null;
  }
}
