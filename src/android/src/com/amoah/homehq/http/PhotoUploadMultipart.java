package com.amoah.homehq.http;

import com.amoah.homehq.photos.PhotoUploadPolicy;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PushbackInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class PhotoUploadMultipart {
  private static final int MAX_HEADER_BYTES = 8192;
  static final long MAX_BODY_BYTES = PhotoUploadPolicy.MAX_BATCH_FILES
      * (PhotoUploadPolicy.MAX_IMAGE_BYTES + MAX_HEADER_BYTES + 256);
  private static final Pattern BOUNDARY = Pattern.compile("(?:^|;)\\s*boundary\\s*=\\s*(?:\"([^\"]+)\"|([^;\\s]+))", Pattern.CASE_INSENSITIVE);
  private static final Pattern PHOTO_NAME = Pattern.compile("(?:^|;)\\s*name\\s*=\\s*\"photos\"\\s*(?:;|$)", Pattern.CASE_INSENSITIVE);
  private static final Pattern FILENAME = Pattern.compile("(?:^|;)\\s*filename\\s*=\\s*\"[^\"\\r\\n]+\"\\s*(?:;|$)", Pattern.CASE_INSENSITIVE);

  static final class BadUpload extends IOException {
    final int status;
    final int fileIndex;

    BadUpload(int status, int fileIndex, String message) {
      super(message);
      this.status = status;
      this.fileIndex = fileIndex;
    }
  }

  private PhotoUploadMultipart() {}

  static List<File> stage(InputStream input, String contentType, long contentLength, File stagingDirectory) throws IOException {
    if (contentLength < 0) throw new BadUpload(411, -1, "The upload must include its size.");
    if (contentLength > MAX_BODY_BYTES) throw new BadUpload(413, -1, "The upload is too large.");
    String boundary = boundary(contentType);
    byte[] separator = ("\r\n--" + boundary).getBytes(StandardCharsets.US_ASCII);
    LimitedInput limited = new LimitedInput(input, contentLength);
    PushbackInputStream body = new PushbackInputStream(new BufferedInputStream(limited), 4);
    List<File> files = new ArrayList<>();
    boolean complete = false;
    try {
      if (!line(body, MAX_HEADER_BYTES).equals("--" + boundary)) throw malformed(-1);
      boolean last = false;
      while (!last) {
        int index = files.size();
        if (index >= PhotoUploadPolicy.MAX_BATCH_FILES) throw new BadUpload(413, -1, "Choose up to 10 photos per upload.");
        readHeaders(body, index);
        if (!stagingDirectory.isDirectory() && !stagingDirectory.mkdirs() && !stagingDirectory.isDirectory()) {
          throw new IOException("Cannot create upload staging directory.");
        }
        File file = File.createTempFile("photo-", ".part", stagingDirectory);
        files.add(file);
        try (OutputStream output = new BufferedOutputStream(new FileOutputStream(file))) {
          last = copyPart(body, output, separator, index);
        }
      }
      int first = body.read();
      if (first != -1 && (first != '\r' || body.read() != '\n' || body.read() != -1)) throw malformed(-1);
      if (limited.remaining != 0) throw malformed(-1);
      complete = true;
      return files;
    } finally {
      if (!complete) {
        for (File file : files) file.delete();
      }
    }
  }

  private static String boundary(String contentType) throws BadUpload {
    if (contentType == null || !contentType.split(";", 2)[0].trim().equalsIgnoreCase("multipart/form-data")) {
      throw new BadUpload(415, -1, "Use a multipart photo upload.");
    }
    Matcher match = BOUNDARY.matcher(contentType);
    if (!match.find()) throw malformed(-1);
    String value = match.group(1) != null ? match.group(1) : match.group(2);
    if (value.length() > 70 || !value.matches("[A-Za-z0-9'()+_,./:=?-]+")) throw malformed(-1);
    return value;
  }

  private static void readHeaders(InputStream input, int index) throws IOException {
    int size = 0;
    boolean disposition = false;
    while (true) {
      String header = line(input, MAX_HEADER_BYTES - size);
      size += header.length() + 2;
      if (size > MAX_HEADER_BYTES) throw malformed(index);
      if (header.isEmpty()) break;
      int colon = header.indexOf(':');
      if (colon <= 0) throw malformed(index);
      String name = header.substring(0, colon).trim().toLowerCase(Locale.US);
      if (name.equals("content-disposition")) {
        if (disposition) throw malformed(index);
        String value = header.substring(colon + 1).trim();
        if (!value.split(";", 2)[0].trim().equalsIgnoreCase("form-data")
            || !PHOTO_NAME.matcher(value).find() || !FILENAME.matcher(value).find()) throw malformed(index);
        disposition = true;
      }
    }
    if (!disposition) throw malformed(index);
  }

  private static String line(InputStream input, int limit) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    while (bytes.size() < limit) {
      int value = input.read();
      if (value == -1 || value == '\n') throw malformed(-1);
      if (value == '\r') {
        if (input.read() != '\n') throw malformed(-1);
        return new String(bytes.toByteArray(), StandardCharsets.ISO_8859_1);
      }
      bytes.write(value);
    }
    throw malformed(-1);
  }

  private static boolean copyPart(PushbackInputStream input, OutputStream output, byte[] separator, int index) throws IOException {
    int matched = 0;
    int written = 0;
    while (true) {
      int value = input.read();
      if (value == -1) throw malformed(index);
      if (value == (separator[matched] & 0xff)) {
        matched++;
        if (matched < separator.length) continue;
        int first = input.read();
        int second = input.read();
        if (first == '\r' && second == '\n') return false;
        if (first == '-' && second == '-') {
          int third = input.read();
          if (third == -1) return true;
          int fourth = input.read();
          if (third == '\r' && fourth == '\n') {
            input.unread(fourth);
            input.unread(third);
            return true;
          }
          if (fourth != -1) input.unread(fourth);
          input.unread(third);
        }
        if (first == -1 || second == -1) throw malformed(index);
        output.write(separator);
        written += separator.length;
        input.unread(second);
        input.unread(first);
        matched = 0;
      } else {
        if (matched > 0) {
          output.write(separator, 0, matched);
          written += matched;
          matched = 0;
        }
        if (value == (separator[0] & 0xff)) matched = 1;
        else {
          output.write(value);
          written++;
        }
      }
      if (written > PhotoUploadPolicy.MAX_IMAGE_BYTES) throw new BadUpload(413, index, "Each photo must be 20 MiB or smaller.");
    }
  }

  private static BadUpload malformed(int index) {
    return new BadUpload(400, index, "The photo upload is incomplete or invalid.");
  }

  private static final class LimitedInput extends FilterInputStream {
    long remaining;

    LimitedInput(InputStream input, long length) {
      super(input);
      remaining = length;
    }

    @Override public int read() throws IOException {
      if (remaining == 0) return -1;
      int value = in.read();
      if (value != -1) remaining--;
      return value;
    }

    @Override public int read(byte[] bytes, int offset, int length) throws IOException {
      if (remaining == 0) return -1;
      int count = in.read(bytes, offset, (int) Math.min(length, remaining));
      if (count > 0) remaining -= count;
      return count;
    }
  }
}
