package com.amoah.homehq.app;

import com.amoah.homehq.MainActivity;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.widget.Button;

final class DashboardReturn {
  static final int HEIGHT_DP = 52;

  private DashboardReturn() { }

  static void open(Context context) {
    ComponentName dashboard = new ComponentName(context, MainActivity.class);
    ActivityManager manager = context.getSystemService(ActivityManager.class);
    for (ActivityManager.AppTask task : manager.getAppTasks()) {
      try {
        if (dashboard.equals(task.getTaskInfo().topActivity)) {
          // This frame can deliver a new intent to HomeHQ without moving its task above Settings.
          task.moveToFront();
          return;
        }
      } catch (IllegalArgumentException taskRemoved) {
        // The task disappeared after getAppTasks(). Start HomeHQ below if no other task matches.
      }
    }
    // Wi-Fi Settings can be above HomeHQ in the same task. Clear it from the stack.
    context.startActivity(new Intent(context, MainActivity.class)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
  }

  static Button createButton(Context context) {
    Button button = new Button(context);
    button.setText("Back to HomeHQ");
    button.setAllCaps(false);
    button.setTextColor(Color.WHITE);
    button.setTextSize(16);
    button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    int padding = dp(context, 18);
    button.setPadding(padding, 0, padding, 0);
    button.setElevation(dp(context, 3));

    GradientDrawable surface = new GradientDrawable();
    surface.setColor(Color.rgb(49, 81, 68));
    surface.setCornerRadius(dp(context, 14));
    surface.setStroke(dp(context, 1), Color.rgb(122, 150, 137));
    button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), surface, null));
    button.setOnClickListener(view -> open(context));
    return button;
  }

  private static int dp(Context context, int value) {
    return Math.round(value * context.getResources().getDisplayMetrics().density);
  }
}
