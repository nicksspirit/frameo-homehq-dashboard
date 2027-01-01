package com.amoah.homehq.photos;

import java.io.IOException;

public final class PhotoUploadFailure extends IOException {
  public final int status;
  public final int fileIndex;

  public PhotoUploadFailure(int status, int fileIndex, String message) {
    super(message);
    this.status = status;
    this.fileIndex = fileIndex;
  }
}
