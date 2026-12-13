package top.bogey.touch_tool.service.display;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.MotionEvent;
import android.widget.FrameLayout;

// 真机截图和录制用的静态画面，只打包进测试 APK。
public class DisplayTestActivity extends Activity {
    private FrameLayout content;
    private boolean touches;
    private float startX;
    private float startY;
    private boolean bent;
    private boolean multi;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        content = new FrameLayout(this);
        showColor(getIntent());
        setContentView(content);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        showColor(intent);
    }

    private void showColor(Intent intent) {
        touches = intent.getBooleanExtra("touches", false);
        content.setBackgroundColor(intent.getBooleanExtra("blue", false) ? Color.BLUE : Color.RED);
    }

    // 用纯色回报真正收到的触摸类型，测试通过副屏截图读取。
    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (!touches) return super.dispatchTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                startX = event.getX();
                startY = event.getY();
                bent = false;
                multi = false;
            }
            case MotionEvent.ACTION_POINTER_DOWN -> multi = true;
            case MotionEvent.ACTION_MOVE -> bent |= Math.abs(event.getX() - startX) > 60;
            case MotionEvent.ACTION_UP -> {
                int color = multi ? Color.CYAN : bent ? Color.GREEN
                        : Math.abs(event.getY() - startY) > 60 ? Color.BLUE
                        : event.getEventTime() - event.getDownTime() >= 500 ? Color.YELLOW : Color.WHITE;
                content.setBackgroundColor(color);
            }
            case MotionEvent.ACTION_CANCEL -> content.setBackgroundColor(Color.MAGENTA);
        }
        return true;
    }
}
