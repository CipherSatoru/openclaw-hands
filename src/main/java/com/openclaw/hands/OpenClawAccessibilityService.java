package com.openclaw.hands;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONObject;

public class OpenClawAccessibilityService extends AccessibilityService {

    private static final String TAG = "OpenClaw-Accessibility";
    public static OpenClawAccessibilityService instance;

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // We primarily respond to programmatic requests, not events
    }

    @Override
    public void onInterrupt() {
        Log.w(TAG, "Accessibility service interrupted");
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        Log.i(TAG, "Accessibility service connected");
    }

    @Override
    public void onDestroy() {
        instance = null;
        super.onDestroy();
    }

    public boolean performTap(int x, int y) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false;
        Path path = new Path();
        path.moveTo(x, y);
        GestureDescription.Builder builder = new GestureDescription.Builder();
        builder.addStroke(new GestureDescription.StrokeDescription(path, 0, 100));
        return dispatchGesture(builder.build(), new GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription gestureDescription) {
                Log.d(TAG, "Tap completed at " + x + "," + y);
            }
            @Override
            public void onCancelled(GestureDescription gestureDescription) {
                Log.w(TAG, "Tap cancelled at " + x + "," + y);
            }
        }, null);
    }

    public boolean performSwipe(int x1, int y1, int x2, int y2, int durationMs) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false;
        Path path = new Path();
        path.moveTo(x1, y1);
        path.lineTo(x2, y2);
        GestureDescription.Builder builder = new GestureDescription.Builder();
        builder.addStroke(new GestureDescription.StrokeDescription(path, 0, durationMs));
        return dispatchGesture(builder.build(), null, null);
    }

    public void performTypeText(String text) {
        AccessibilityNodeInfo focused = getRootInActiveWindow();
        if (focused == null) return;

        // Find the focused editable node
        AccessibilityNodeInfo editable = findEditableNode(focused);
        if (editable == null) {
            Log.w(TAG, "No editable field found");
            return;
        }

        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
        editable.recycle();
    }

    private AccessibilityNodeInfo findEditableNode(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isEditable() && node.isFocused()) return node;

        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                AccessibilityNodeInfo found = findEditableNode(child);
                if (found != null) {
                    return found;
                }
                child.recycle();
            }
        }
        return null;
    }

    public void performKey(int keyCode) {
        // Use InputConnection via accessibility to inject key events
        // This works for BACK, HOME, etc. via global actions
        switch (keyCode) {
            case KeyEvent.KEYCODE_BACK:
                performGlobalAction(GLOBAL_ACTION_BACK);
                break;
            case KeyEvent.KEYCODE_HOME:
                performGlobalAction(GLOBAL_ACTION_HOME);
                break;
            case KeyEvent.KEYCODE_APP_SWITCH:
                performGlobalAction(GLOBAL_ACTION_RECENTS);
                break;
            default:
                Log.w(TAG, "Unsupported key code: " + keyCode);
        }
    }

    public String getUITree() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return "{\"error\":\"no root window\"}";
            JSONObject json = nodeToJson(root);
            root.recycle();
            return json.toString();
        } catch (Exception e) {
            return "{\"error\":\"" + e.getMessage() + "\"}";
        }
    }

    private JSONObject nodeToJson(AccessibilityNodeInfo node) throws Exception {
        JSONObject json = new JSONObject();
        json.put("className", node.getClassName() != null ? node.getClassName().toString() : "");
        json.put("text", node.getText() != null ? node.getText().toString() : "");
        json.put("contentDescription", node.getContentDescription() != null ?
                node.getContentDescription().toString() : "");
        json.put("packageName", node.getPackageName() != null ?
                node.getPackageName().toString() : "");
        json.put("clickable", node.isClickable());
        json.put("editable", node.isEditable());
        json.put("scrollable", node.isScrollable());
        json.put("enabled", node.isEnabled());
        json.put("checked", node.isChecked());

        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        json.put("bounds", bounds.toShortString());

        JSONArray children = new JSONArray();
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                children.put(nodeToJson(child));
                child.recycle();
            }
        }
        if (children.length() > 0) {
            json.put("children", children);
        }
        return json;
    }

    public String getAllText() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return "";
            StringBuilder sb = new StringBuilder();
            collectText(root, sb);
            root.recycle();
            return sb.toString().trim();
        } catch (Exception e) {
            return "";
        }
    }

    private void collectText(AccessibilityNodeInfo node, StringBuilder sb) {
        if (node == null) return;
        CharSequence text = node.getText();
        if (text != null && text.length() > 0) {
            sb.append(text.toString()).append("\n");
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                collectText(child, sb);
                child.recycle();
            }
        }
    }

    public boolean clickByText(String text) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        boolean result = clickNodeByText(root, text);
        root.recycle();
        return result;
    }

    private boolean clickNodeByText(AccessibilityNodeInfo node, String text) {
        if (node == null) return false;

        CharSequence nodeText = node.getText();
        CharSequence desc = node.getContentDescription();
        if ((nodeText != null && nodeText.toString().toLowerCase().contains(text.toLowerCase())) ||
            (desc != null && desc.toString().toLowerCase().contains(text.toLowerCase()))) {
            if (node.isClickable()) {
                return node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            }
        }

        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                if (clickNodeByText(child, text)) {
                    child.recycle();
                    return true;
                }
                child.recycle();
            }
        }
        return false;
    }
}
