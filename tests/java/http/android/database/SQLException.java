package android.database;

public class SQLException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public SQLException(String message) {
    super(message);
  }
}
