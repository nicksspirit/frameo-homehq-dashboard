package com.amoah.homehq.app;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Optional navigation for frames whose firmware omits the Android navigation bar. */
public class NavigationService extends AccessibilityService {
  private static NavigationService instance;
  private static boolean dashboardVisible;
  private WindowManager windows;
  private LinearLayout bar;
  private WindowManager.LayoutParams position;
  private boolean attached;

  public static boolean isConnected() {
    return instance != null;
  }

  public static void setDashboardVisible(boolean visible) {
    dashboardVisible = visible;
    if (instance != null) instance.updateVisibility();
  }

  @Override
  protected void onServiceConnected() {
    instance = this;
    windows = (WindowManager) getSystemService(WINDOW_SERVICE);
    bar = new LinearLayout(this);
    bar.setGravity(Gravity.CENTER_VERTICAL);
    bar.setPadding(dp(5), dp(5), dp(5), dp(5));
    GradientDrawable background = new GradientDrawable();
    background.setColor(Color.rgb(28, 28, 28));
    background.setCornerRadius(dp(18));
    background.setStroke(dp(1), Color.DKGRAY);
    bar.setBackground(background);
    position = new WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT);
    position.gravity = Gravity.BOTTOM | Gravity.RIGHT;
    position.x = getSharedPreferences("dashboard", 0).getInt("nav_x", dp(12));
    position.y = getSharedPreferences("dashboard", 0).getInt("nav_y", dp(12));
    position.setTitle("HomeHQ navigation");

    TextView handle = new TextView(this);
    handle.setText("\u283F");
    handle.setTextColor(Color.LTGRAY);
    handle.setTextSize(22);
    handle.setGravity(Gravity.CENTER);
    handle.setContentDescription("Drag navigation controls");
    handle.setPadding(0, 0, 0, 0);
    View dragTarget = new View(this);
    dragTarget.setContentDescription("Drag navigation controls");
    FrameLayout dragLayer = new FrameLayout(this);
    dragLayer.addView(handle, new FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    dragLayer.addView(dragTarget, new FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    bar.addView(dragLayer, new LinearLayout.LayoutParams(dp(48), dp(DashboardReturn.HEIGHT_DP)));
    dragTarget.setOnTouchListener(new View.OnTouchListener() {
      float startX, startY;
      int oldX, oldY;
      @Override public boolean onTouch(View view, MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
          startX = event.getRawX(); startY = event.getRawY();
          oldX = position.x; oldY = position.y;
          dragLayer.animate().scaleX(1.08f).scaleY(1.08f).setDuration(100).start();
        } else if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
          int maxX = Math.max(0, getResources().getDisplayMetrics().widthPixels - bar.getWidth());
          int maxY = Math.max(0, getResources().getDisplayMetrics().heightPixels - bar.getHeight());
          position.x = Math.max(0, Math.min(maxX, oldX - (int) (event.getRawX() - startX)));
          position.y = Math.max(0, Math.min(maxY, oldY - (int) (event.getRawY() - startY)));
          windows.updateViewLayout(bar, position);
        } else if (event.getActionMasked() == MotionEvent.ACTION_UP
            || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
          dragLayer.animate().scaleX(1f).scaleY(1f).setDuration(130).start();
          if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            getSharedPreferences("dashboard", 0).edit()
                .putInt("nav_x", position.x).putInt("nav_y", position.y).apply();
            view.performClick();
          }
        }
        return true;
      }
    });
    Button button = new Button(this);
    button.setText("Back");
    button.setAllCaps(false);
    button.setTextColor(Color.WHITE);
    button.setTextSize(16);
    button.setBackgroundColor(Color.TRANSPARENT);
    button.setPadding(dp(14), 0, dp(14), 0);
    button.setOnClickListener(view -> performGlobalAction(GLOBAL_ACTION_BACK));
    bar.addView(button, new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT, dp(DashboardReturn.HEIGHT_DP)));
    bar.addView(DashboardReturn.createButton(this), new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT, dp(DashboardReturn.HEIGHT_DP)));
    updateVisibility();
  }

  private void updateVisibility() {
    if (bar == null) return;
    if (!dashboardVisible && !attached) {
      windows.addView(bar, position);
      attached = true;
    } else if (dashboardVisible && attached) {
      windows.removeView(bar);
      attached = false;
    }
  }

  private int dp(int value) {
    return Math.round(value * getResources().getDisplayMetrics().density);
  }

  // This service performs navigation actions; it does not inspect other apps' content.
  @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
  @Override public void onInterrupt() { }
  @Override public void onDestroy() {
    if (attached) windows.removeView(bar);
    attached = false;
    if (instance == this) instance = null;
    super.onDestroy();
  }
}
