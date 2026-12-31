package com.amoah.homehq.todo;

public record TodoTask(
    String id,
    String title,
    String assignedDate,
    String createdDate,
    long createdAt,
    String completedDate,
    Long completedAt) {
  public TodoTask {
    if (id == null || id.isEmpty()) throw new IllegalArgumentException("id is required");
    if (title == null || title.trim().isEmpty()) throw new IllegalArgumentException("title is required");
    title = title.trim();
    if (assignedDate == null || createdDate == null) throw new IllegalArgumentException("dates are required");
    if ((completedDate == null) != (completedAt == null)) {
      throw new IllegalArgumentException("completion date and time must both be present or absent");
    }
  }

  public boolean completed() {
    return completedDate != null;
  }
}
