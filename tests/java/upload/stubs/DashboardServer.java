package com.amoah.homehq.http;

import java.io.IOException;
import java.io.InputStream;
import org.json.JSONException;

final class DashboardServer {
  interface Assets { InputStream open(String name) throws IOException; }
  interface PhotoUploadActions {
    String start() throws JSONException;
    String state() throws JSONException;
    String close(String sessionId) throws JSONException;
  }
}
