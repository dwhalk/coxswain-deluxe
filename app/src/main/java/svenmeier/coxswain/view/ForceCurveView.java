package svenmeier.coxswain.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;

import propoid.util.content.Preference;
import svenmeier.coxswain.R;
import svenmeier.coxswain.rower.ForceCurve;

/**
 * The force curve of the last drive, the two before fainter, while rowing.
 * Shows itself with the first curve, if switched on in the settings.
 */
public class ForceCurveView extends View {

	private static final long REFRESH = 100;

	private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);

	private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);

	private final Paint older = new Paint(Paint.ANTI_ALIAS_FLAG);

	private final Paint base = new Paint(Paint.ANTI_ALIAS_FLAG);

	private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);

	private final Paint target = new Paint(Paint.ANTI_ALIAS_FLAG);

	private final Path path = new Path();

	private final String title;

	private float[][] curves = new float[0][];

	private int count = -1;

	private ForceCurve source;

	private final Runnable refresh = new Runnable() {
		@Override
		public void run() {
			poll();
			postDelayed(this, REFRESH);
		}
	};

	public ForceCurveView(Context context) {
		this(context, null);
	}

	public ForceCurveView(Context context, AttributeSet attrs) {
		super(context, attrs);

		int accent = Ui.color(context, R.attr.cx_accent);
		int text = Ui.color(context, R.attr.cx_text);
		int muted = Ui.color(context, R.attr.cx_muted);

		fill.setStyle(Paint.Style.FILL);
		fill.setColor(accent);
		fill.setAlpha(90);

		line.setStyle(Paint.Style.STROKE);
		line.setStrokeWidth(Ui.dp(context, 3));
		line.setStrokeJoin(Paint.Join.ROUND);
		line.setStrokeCap(Paint.Cap.ROUND);
		line.setColor(accent);

		older.setStyle(Paint.Style.STROKE);
		older.setStrokeWidth(Ui.dp(context, 2));
		older.setStrokeJoin(Paint.Join.ROUND);
		older.setColor(text);

		base.setStyle(Paint.Style.STROKE);
		base.setStrokeWidth(Ui.dp(context, 1));
		base.setColor(muted);
		base.setAlpha(110);

		target.setStyle(Paint.Style.STROKE);
		target.setStrokeWidth(Ui.dp(context, 2));
		target.setColor(Ui.color(context, R.attr.cx_good));
		target.setPathEffect(new android.graphics.DashPathEffect(new float[]{Ui.dp(context, 6), Ui.dp(context, 4)}, 0));

		label.setColor(muted);
		label.setTextSize(Ui.dp(context, 11));
		label.setFakeBoldText(true);
		label.setLetterSpacing(0.08f);

		title = context.getString(R.string.force_curve_label).toUpperCase();

		if (!isInEditMode()) {
			setVisibility(GONE);
		}
	}

	public static boolean isEnabled(Context context) {
		return Preference.getBoolean(context, R.string.preference_workout_force_curve).fallback(true).get();
	}

	@Override
	protected void onAttachedToWindow() {
		super.onAttachedToWindow();

		if (!isInEditMode() && isEnabled(getContext())) {
			post(refresh);
		}
	}

	@Override
	protected void onDetachedFromWindow() {
		removeCallbacks(refresh);

		super.onDetachedFromWindow();
	}

	/**
	 * Look for a new curve.
	 */
	void poll() {
		ForceCurve current = ForceCurve.get();
		if (current != source) {
			source = current;
			count = -1;
		}

		if (current == null) {
			show(new float[0][]);
			return;
		}

		int now = current.getCount();
		if (now != count) {
			count = now;
			show(current.getCurves());
		}
	}

	void show(float[][] curves) {
		this.curves = curves;

		// appears with the first curve and stays for the workout
		if (curves.length > 0 && getVisibility() != VISIBLE) {
			setVisibility(VISIBLE);
		}

		invalidate();
	}

	@Override
	protected void onDraw(Canvas canvas) {
		super.onDraw(canvas);

		float pad = Ui.dp(getContext(), 12);
		float left = getPaddingLeft() + pad;
		float right = getWidth() - getPaddingRight() - pad;
		float top = getPaddingTop() + pad + label.getTextSize() + Ui.dp(getContext(), 4);
		float bottom = getHeight() - getPaddingBottom() - pad;

		canvas.drawText(title, left, getPaddingTop() + pad + label.getTextSize() * 0.8f, label);
		canvas.drawLine(left, bottom, right, bottom, base);

		if (curves.length == 0 || right <= left || bottom <= top) {
			return;
		}

		float max = 0;
		for (float[] curve : curves) {
			for (float value : curve) {
				max = Math.max(max, value);
			}
		}
		if (max <= 0) {
			return;
		}

		float[] ideal = ideal(curves[0]);
		if (ideal != null) {
			for (float value : ideal) {
				max = Math.max(max, value);
			}
		}

		// older first, fading
		for (int c = curves.length - 1; c >= 1; c--) {
			older.setAlpha(c == 1 ? 70 : 35);
			trace(curves[c], max, left, top, right, bottom);
			canvas.drawPath(path, older);
		}

		trace(curves[0], max, left, top, right, bottom);
		canvas.drawPath(path, line);
		path.lineTo(right, bottom);
		path.lineTo(left, bottom);
		path.close();
		canvas.drawPath(path, fill);

		if (ideal != null) {
			trace(ideal, max, left, top, right, bottom);
			canvas.drawPath(path, target);
		}
	}

	/**
	 * The ideal stroke of the stroke coach to aim for, scaled to the latest curve by the power, or {@code null}.
	 */
	private float[] ideal(float[] latest) {
		svenmeier.coxswain.gym.StrokeCoach coach = svenmeier.coxswain.gym.StrokeCoach.get();
		if (coach == null) {
			return null;
		}
		svenmeier.coxswain.gym.StrokeCoach.Stroke ideal = coach.getIdeal();
		svenmeier.coxswain.gym.StrokeCoach.Stroke last = coach.getLastStroke();
		if (ideal == null || ideal.curve == null || ideal.curve.length != latest.length) {
			return null;
		}

		float peak = 0;
		for (float value : latest) {
			peak = Math.max(peak, value);
		}
		float scale = 1;
		if (last != null && last.power > 0) {
			scale = Math.max(0.5f, Math.min(2f, ideal.power / last.power));
		}

		float[] scaled = new float[ideal.curve.length];
		for (int i = 0; i < scaled.length; i++) {
			scaled[i] = ideal.curve[i] * peak * scale;
		}
		return scaled;
	}

	/**
	 * A smooth path through the values.
	 */
	private void trace(float[] values, float max, float left, float top, float right, float bottom) {
		path.reset();

		int n = values.length;
		float[] xs = new float[n];
		float[] ys = new float[n];
		for (int i = 0; i < n; i++) {
			xs[i] = left + (right - left) * i / (n - 1);
			ys[i] = bottom - (bottom - top) * Math.max(0, values[i]) / (max * 1.08f);
		}

		path.moveTo(xs[0], ys[0]);
		for (int i = 0; i < n - 1; i++) {
			// Catmull-Rom as cubic Bezier
			float x0 = xs[Math.max(i - 1, 0)], y0 = ys[Math.max(i - 1, 0)];
			float x3 = xs[Math.min(i + 2, n - 1)], y3 = ys[Math.min(i + 2, n - 1)];
			float c1x = xs[i] + (xs[i + 1] - x0) / 6, c1y = ys[i] + (ys[i + 1] - y0) / 6;
			float c2x = xs[i + 1] - (x3 - xs[i]) / 6, c2y = ys[i + 1] - (y3 - ys[i]) / 6;
			path.cubicTo(c1x, c1y, c2x, Math.min(c2y, bottom), xs[i + 1], ys[i + 1]);
		}
	}
}
