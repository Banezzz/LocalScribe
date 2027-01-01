package org.localscribe;

import android.graphics.*;
import android.graphics.drawable.Drawable;

// All icons share a 24-unit grid. Only the launcher mark has a solid background.
final class StudioIcon extends Drawable {
    enum Kind { LOGO, MIC, STOP, KEYS, MODEL, SETTINGS, SHIELD, DOWN, NEXT, CHECK,
        COPY, DELETE, UNDO, WAND, WORDS, VOICE, LANGUAGE, FILE, TUNE, PLUS }
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Kind kind;

    StudioIcon(Kind kind, int color, int size) {
        this.kind = kind;
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setStrokeJoin(Paint.Join.ROUND);
        pen.setStrokeWidth(1.85f);
        pen.setColor(color);
        setBounds(0, 0, size, size);
    }

    private void line(Canvas canvas, float... points) {
        Path path = new Path();
        path.moveTo(points[0], points[1]);
        for (int n = 2; n < points.length; n += 2) path.lineTo(points[n], points[n + 1]);
        canvas.drawPath(path, pen);
    }

    @Override public void draw(Canvas c) {
        int alpha = pen.getAlpha(), color = pen.getColor();
        c.save();
        c.translate(getBounds().left, getBounds().top);
        c.scale(getBounds().width() / 24f, getBounds().height() / 24f);
        switch (kind) {
            case LOGO:
                pen.setStyle(Paint.Style.FILL);
                c.drawRoundRect(0,0,24,24,7,7,pen);
                pen.setColor(Color.WHITE);
                pen.setAlpha(alpha);
                pen.setStyle(Paint.Style.STROKE);
                pen.setStrokeWidth(2.2f);
                c.drawLines(new float[]{4.8f,11,4.8f,13,8.4f,8,8.4f,16,12,5,12,19,15.6f,9,15.6f,15,19.2f,11,19.2f,13},pen);
                break;
            case STOP:
                pen.setStyle(Paint.Style.FILL);
                c.drawRoundRect(5,5,19,19,3,3,pen);
                break;
            case MIC:
                c.drawRoundRect(8.5f,2,15.5f,15,3.5f,3.5f,pen);
                c.drawArc(5,5,19,19,0,180,false,pen);
                line(c,12,19,12,22);
                line(c,9,22,15,22);
                break;
            case KEYS:
                c.drawRoundRect(1.75f,5,22.25f,19,3,3,pen);
                for (int y = 9; y <= 12; y += 3)
                    for (int x = 6; x <= 18; x += 3) c.drawPoint(x,y,pen);
                line(c,8,15.5f,16,15.5f);
                break;
            case MODEL:
                line(c,2,7.5f,12,2.5f,22,7.5f,12,12.5f,2,7.5f);
                line(c,2,12,12,17,22,12);
                line(c,2,16.5f,12,21.5f,22,16.5f);
                break;
            case SETTINGS: case TUNE:
                for (int i=0; i<3; i++) {
                    int x = i == 1 ? 16 : 8, y = 5 + i * 7;
                    c.drawCircle(x,y,2,pen);
                    line(c,3,y,x-2,y);
                    line(c,x+2,y,21,y);
                }
                break;
            case SHIELD:
                Path path = new Path();
                path.moveTo(12,2); path.lineTo(20,5); path.lineTo(20,11);
                path.quadTo(20,18,12,22); path.quadTo(4,18,4,11);
                path.lineTo(4,5); path.close(); c.drawPath(path,pen);
                line(c,8.5f,12,11,14.5f,15.5f,9.5f);
                break;
            case DOWN: line(c,6,9,12,15,18,9); break;
            case NEXT: line(c,9,6,15,12,9,18); break;
            case CHECK: line(c,4,12,9.5f,17.5f,20,7); break;
            case COPY:
                c.drawRoundRect(8,8,21,21,2.5f,2.5f,pen);
                line(c,5,16,3,16,3,3,16,3,16,5); break;
            case DELETE:
                line(c,3,6,21,6); line(c,9,3,15,3);
                line(c,5,6,6,21,18,21,19,6); line(c,10,10,10,17); line(c,14,10,14,17); break;
            case UNDO:
                line(c,8,5,3,10,8,15); line(c,3,10,14,10);
                c.drawArc(7,10,21,24,-90,90,false,pen); break;
            case WAND:
                line(c,3,18,15,6,18,9,6,21,3,18); line(c,12,9,15,12);
                line(c,6,3,6,9); line(c,3,6,9,6); line(c,19,14,19,18); line(c,17,16,21,16); break;
            case WORDS:
                c.drawRoundRect(4,3,20,21,2,2,pen); line(c,8,3,8,21);
                line(c,11,8,16,8); line(c,11,12,14,12); break;
            case VOICE:
                c.drawLines(new float[]{3,10,3,14,7.5f,6,7.5f,18,12,3,12,21,16.5f,8,16.5f,16,21,10,21,14},pen); break;
            case LANGUAGE:
                c.drawCircle(12,12,9,pen); c.drawOval(8,3,16,21,pen); line(c,3,12,21,12); break;
            case FILE:
                line(c,3,6,10,6,12,8,21,8,21,20,3,20,3,6); break;
            case PLUS: line(c,12,5,12,19); line(c,5,12,19,12); break;
        }
        pen.setColor(color);
        pen.setStrokeWidth(1.85f);
        pen.setStyle(Paint.Style.STROKE);
        c.restore();
    }
    @Override public int getIntrinsicWidth() { return getBounds().width(); }
    @Override public int getIntrinsicHeight() { return getBounds().height(); }
    @Override public void setAlpha(int value) { pen.setAlpha(value); }
    @Override public void setColorFilter(ColorFilter value) { pen.setColorFilter(value); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
