package ru.plantcare.monitor.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Лёгкий линейный график с заливкой и подписями осей (без сторонних библиотек). */
public class LineChartView extends View {
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint emptyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotInnerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final float density;
    private final float scaledDensity;

    private List<Float> values = new ArrayList<>();
    private List<Long> timestamps = new ArrayList<>();
    private int decimals = 0;
    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm", Locale.getDefault());

    public LineChartView(Context context) {
        this(context, null);
    }

    public LineChartView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        scaledDensity = getResources().getDisplayMetrics().scaledDensity;
        initPaints();
    }

    private void initPaints() {
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(dp(2.5f));
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);

        fillPaint.setStyle(Paint.Style.FILL);

        gridPaint.setColor(0xFFE3EBE3);
        gridPaint.setStrokeWidth(dp(1f));

        textPaint.setColor(0xFF7D8C80);
        textPaint.setTextSize(sp(11f));

        emptyPaint.setColor(0xFF7D8C80);
        emptyPaint.setTextSize(sp(14f));
        emptyPaint.setTextAlign(Paint.Align.CENTER);

        dotPaint.setStyle(Paint.Style.FILL);
        dotInnerPaint.setColor(Color.WHITE);
        dotInnerPaint.setStyle(Paint.Style.FILL);
    }

    /**
     * Задать данные графика.
     *
     * @param newValues     значения в хронологическом порядке (старые → новые)
     * @param newTimestamps метки времени (epoch millis), могут быть пустыми
     * @param color         цвет линии
     * @param newDecimals   количество знаков после запятой на оси Y
     */
    public void setData(List<Float> newValues, List<Long> newTimestamps, int color, int newDecimals) {
        values = new ArrayList<>(newValues);
        timestamps = newTimestamps != null ? new ArrayList<>(newTimestamps) : new ArrayList<>();
        decimals = newDecimals;
        linePaint.setColor(color);
        dotPaint.setColor(color);
        invalidate();
    }

    public void clearData() {
        values.clear();
        timestamps.clear();
        invalidate();
    }

    private float dp(float value) {
        return value * density;
    }

    private float sp(float value) {
        return value * scaledDensity;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int width = getWidth();
        int height = getHeight();
        if (width == 0 || height == 0) {
            return;
        }
        float left = dp(46f);
        float right = width - dp(12f);
        float top = dp(14f);
        float bottom = height - dp(26f);

        if (values.isEmpty() || right <= left || bottom <= top) {
            canvas.drawText("Нет данных для графика", width / 2f, height / 2f, emptyPaint);
            return;
        }

        float plotLeft = left + dp(4f);
        float plotRight = right - dp(4f);

        float min = Float.MAX_VALUE;
        float max = -Float.MAX_VALUE;
        for (float value : values) {
            min = Math.min(min, value);
            max = Math.max(max, value);
        }
        if (max - min < 1e-6f) {
            min -= 1f;
            max += 1f;
        }
        float padding = (max - min) * 0.15f;
        float yMin = min - padding;
        float yMax = max + padding;
        if (min >= 0f && yMin < 0f) {
            yMin = 0f;
        }
        if (yMax - yMin < 1e-6f) {
            yMax = yMin + 1f;
        }

        // Горизонтальная сетка и подписи оси Y.
        textPaint.setTextAlign(Paint.Align.RIGHT);
        for (int i = 0; i <= 4; i++) {
            float y = top + (bottom - top) * i / 4f;
            canvas.drawLine(left, y, right, y, gridPaint);
            float value = yMax - (yMax - yMin) * i / 4f;
            canvas.drawText(formatValue(value), left - dp(6f), y + dp(4f), textPaint);
        }

        int count = values.size();
        float[] xs = new float[count];
        float[] ys = new float[count];
        for (int i = 0; i < count; i++) {
            xs[i] = count == 1
                    ? (plotLeft + plotRight) / 2f
                    : plotLeft + (plotRight - plotLeft) * i / (count - 1f);
            ys[i] = top + (yMax - values.get(i)) / (yMax - yMin) * (bottom - top);
        }

        if (count == 1) {
            drawPoint(canvas, xs[0], ys[0], true);
        } else {
            Path linePath = new Path();
            linePath.moveTo(xs[0], ys[0]);
            for (int i = 1; i < count; i++) {
                float previousX = xs[i - 1];
                float previousY = ys[i - 1];
                float currentX = xs[i];
                float currentY = ys[i];
                float middleX = (previousX + currentX) / 2f;
                linePath.cubicTo(middleX, previousY, middleX, currentY, currentX, currentY);
            }

            Path fillPath = new Path(linePath);
            fillPath.lineTo(xs[count - 1], bottom);
            fillPath.lineTo(xs[0], bottom);
            fillPath.close();

            int color = linePaint.getColor();
            int topColor = Color.argb(64, Color.red(color), Color.green(color), Color.blue(color));
            int bottomColor = Color.argb(0, Color.red(color), Color.green(color), Color.blue(color));
            fillPaint.setShader(new LinearGradient(0f, top, 0f, bottom, topColor, bottomColor, Shader.TileMode.CLAMP));
            canvas.drawPath(fillPath, fillPaint);
            canvas.drawPath(linePath, linePaint);

            if (count <= 24) {
                for (int i = 0; i < count - 1; i++) {
                    drawPoint(canvas, xs[i], ys[i], false);
                }
            }
            drawPoint(canvas, xs[count - 1], ys[count - 1], true);
        }

        // Подписи оси X: начало, середина и конец периода.
        float labelY = bottom + dp(18f);
        if (count == 1) {
            textPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(timeLabel(0), (plotLeft + plotRight) / 2f, labelY, textPaint);
        } else if (count == 2) {
            textPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(timeLabel(0), plotLeft, labelY, textPaint);
            textPaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(timeLabel(1), plotRight, labelY, textPaint);
        } else {
            textPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(timeLabel(0), plotLeft, labelY, textPaint);
            textPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(timeLabel(count / 2), (plotLeft + plotRight) / 2f, labelY, textPaint);
            textPaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(timeLabel(count - 1), plotRight, labelY, textPaint);
        }
    }

    private void drawPoint(Canvas canvas, float x, float y, boolean last) {
        float radius = last ? dp(4.5f) : dp(3f);
        canvas.drawCircle(x, y, radius, dotPaint);
        canvas.drawCircle(x, y, last ? dp(2f) : dp(1.2f), dotInnerPaint);
    }

    private String formatValue(float value) {
        return decimals <= 0
                ? String.format(Locale.getDefault(), "%.0f", value)
                : String.format(Locale.getDefault(), "%.1f", value);
    }

    private String timeLabel(int index) {
        if (index < 0 || index >= timestamps.size()) {
            return "";
        }
        long millis = timestamps.get(index);
        if (millis <= 0L) {
            return "";
        }
        return timeFormat.format(new Date(millis));
    }
}
