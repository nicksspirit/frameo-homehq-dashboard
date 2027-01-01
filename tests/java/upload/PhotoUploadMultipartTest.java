package com.amoah.homehq.http;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

public final class PhotoUploadMultipartTest {
  private static final String BOUNDARY = "test-boundary-123";
  private static final String TYPE = "multipart/form-data; boundary=\"" + BOUNDARY + "\"";

  public static void main(String[] args) throws Exception {
    File directory = Files.createTempDirectory("homehq-upload-stage-").toFile();
    try {
      byte[] first = bytes("photo\r\n--" + BOUNDARY + "X\r\n--" + BOUNDARY + "--Xmore");
      byte[] second = bytes("second photo");
      byte[] body = multipart(first, second);
      InputStream chunked = new ByteArrayInputStream(body) {
        @Override public synchronized int read(byte[] target, int offset, int length) {
          return super.read(target, offset, Math.min(length, 3));
        }
      };
      List<File> files = PhotoUploadMultipart.stage(chunked, TYPE, body.length, directory);
      check(files.size() == 2, "Two files are staged in order");
      check(Arrays.equals(Files.readAllBytes(files.get(0).toPath()), first), "Boundary prefixes remain in the first photo");
      check(Arrays.equals(Files.readAllBytes(files.get(1).toPath()), second), "The second photo remains intact");
      for (File file : files) check(file.delete(), "Staged file can be removed");

      expectFailure(directory, body, TYPE, body.length - 1, 400);
      expectFailure(directory, body, TYPE, body.length + 1, 400);
      expectFailure(directory, body, TYPE, -1, 411);
      expectFailure(directory, body, "application/octet-stream", body.length, 415);
      expectFailure(directory, body, "multipart/form-data; boundary=wrong", body.length, 400);
      byte[] wrongName = bytes(new String(body, StandardCharsets.ISO_8859_1).replace("name=\"photos\"", "name=\"other\""));
      expectFailure(directory, wrongName, TYPE, wrongName.length, 400);
      byte[][] eleven = new byte[11][];
      Arrays.fill(eleven, bytes("a"));
      byte[] tooMany = multipart(eleven);
      expectFailure(directory, tooMany, TYPE, tooMany.length, 413);
      byte[] tooLarge = multipart(new byte[20 * 1024 * 1024 + 1]);
      expectFailure(directory, tooLarge, TYPE, tooLarge.length, 413);
      check(directory.list().length == 0, "Failed uploads leave no staged files");
    } finally {
      File[] remaining = directory.listFiles();
      if (remaining != null) for (File file : remaining) file.delete();
      directory.delete();
    }
  }

  private static byte[] multipart(byte[]... photos) throws IOException {
    ByteArrayOutputStream body = new ByteArrayOutputStream();
    for (int index = 0; index < photos.length; index++) {
      body.write(bytes("--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"photos\"; filename=\"photo-" + index + ".png\"\r\nContent-Type: image/png\r\n\r\n"));
      body.write(photos[index]);
      body.write(bytes("\r\n"));
    }
    body.write(bytes("--" + BOUNDARY + "--\r\n"));
    return body.toByteArray();
  }

  private static byte[] bytes(String text) {
    return text.getBytes(StandardCharsets.ISO_8859_1);
  }

  private static void expectFailure(File directory, byte[] body, String type, long length, int status) throws Exception {
    try {
      PhotoUploadMultipart.stage(new ByteArrayInputStream(body), type, length, directory);
      throw new AssertionError("Expected upload to fail with " + status);
    } catch (PhotoUploadMultipart.BadUpload failure) {
      check(failure.status == status, "Expected " + status + ", got " + failure.status);
      check(directory.list().length == 0, "Partial files must be removed");
    }
  }

  private static void check(boolean condition, String message) {
    if (!condition) throw new AssertionError(message);
  }
}
