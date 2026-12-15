package svenmeier.coxswain.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

import androidx.core.content.res.ResourcesCompat;

import java.util.Locale;

import svenmeier.coxswain.R;
import svenmeier.coxswain.gym.StrokeCoach;

/**
 * The stroke coach while rowing: the ideal stroke, how close the last one came, and the block of strokes.
 * Shows itself while the stroke coach is on.
 */
public class StrokeCoachView extends View {

	private static final long REFRESH = 150;

	private final Paint overline = new Paint(Paint.ANTI_ALIAS_FLAG);

	private final Paint big = new Paint(Paint.ANTI_ALIAS_FLAG);

	private final Paint value = new Paint(Paint.ANTI_ALIAS_FLAG);

	private final Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);

	private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);

	private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);

	private final RectF rect = new RectF();

	private final int text, muted, accent, good, danger;

	private final String title, calibrating, calibratingHint, stroke, watts, meters, rate, ideal;

	private final String[] stages;

	private final String[] tips;

	private StrokeCoach coach;

	private int count = -1;

	private final Runnable refresh = new Runnable() {
		@Override
		public void run() {
			poll();
			postDelayed(this, REFRESH);
		}
	};

	public StrokeCoachView(Context context) {
		this(context, null);
	}

	public StrokeCoachView(Context context, AttributeSet attrs) {
		super(context, attrs);

		text = Ui.color(context, R.attr.cx_text);
		muted = Ui.color(context, R.attr.cx_muted);
		accent = Ui.color(context, R.attr.cx_accent_text);
		good = Ui.color(context, R.attr.cx_good);
		danger = Ui.color(context, R.attr.cx_danger);

		Typeface bold = null;
		Typeface extra = null;
		if (!isInEditMode()) {
			try {
				bold = ResourcesCompat.getFont(context, R.font.barlow_bold);
				extra = ResourcesCompat.getFont(context, R.font.barlow_extrabold);
			} catch (Exception noFont) {
			}
		}

		overline.setColor(muted);
		overline.setTextSize(Ui.dp(context, 11));
		overline.setFakeBoldText(true);
		overline.setLetterSpacing(0.08f);

		big.setTextSize(Ui.dp(context, 40));
		big.setTypeface(extra != null ? extra : Typeface.DEFAULT_BOLD);

		value.setTextSize(Ui.dp(context, 20));
		value.setTypeface(bold != null ? bold : Typeface.DEFAULT_BOLD);
		value.setTextAlign(Paint.Align.CENTER);

		small.setColor(muted);
		small.setTextSize(Ui.dp(context, 11));

		track.setColor(Ui.color(context, R.attr.cx_line));
		bar.setColor(Ui.color(context, R.attr.cx_accent));

		title = context.getString(R.string.stroke_coach_label).toUpperCase(Locale.getDefault());
		calibrating = context.getString(R.string.stroke_coach_calibrating).toUpperCase(Locale.getDefault());
		calibratingHint = context.getString(R.string.stroke_coach_calibrating_hint);
		stroke = context.getString(R.string.stroke_coach_stroke).toUpperCase(Locale.getDefault());
		watts = context.getString(R.string.stroke_coach_watts);
		meters = context.getString(R.string.stroke_coach_meters);
		rate = context.getString(R.string.stroke_coach_rate);
		ideal = context.getString(R.string.stroke_coach_ideal);
		stages = context.getResources().getStringArray(R.array.stroke_coach_stages);
		for (int s = 0; s < stages.length; s++) {
			stages[s] = stages[s].toUpperCase(Locale.getDefault());
		}
		tips = context.getResources().getStringArray(R.array.stroke_coach_tips_screen);

		if (!isInEditMode()) {
			setVisibility(GONE);
		}
	}

	@Override
	protected void onAttachedToWindow() {
		super.onAttachedToWindow();

		if (!isInEditMode()) {
			post(refresh);
		}
	}

	@Override
	protected void onDetachedFromWindow() {
		removeCallbacks(refresh);

		super.onDetachedFromWindow();
	}

	void poll() {
		StrokeCoach current = StrokeCoach.get();
		if (current != coach) {
			coach = current;
			count = -1;
			setVisibility(coach == null ? GONE : VISIBLE);
			invalidate();
		}

		if (coach != null && coach.getCount() != count) {
			count = coach.getCount();
			invalidate();
		}
	}

	private int scoreColor(int score) {
		if (score < 0) {
			return muted;
		} else if (score >= 85) {
			return good;
		} else if (score >= 60) {
			return accent;
		}
		return danger;
	}

	/**
	 * Color of a value by how close it is to the ideal.
	 */
	private int closeColor(float value, float ideal, float tolerance) {
		if (ideal <= 0) {
			return text;
		}
		float off = Math.abs(value - ideal) / (ideal * tolerance);
		if (off < 0.35f) {
			return good;
		} else if (off < 0.8f) {
			return accent;
		}
		return danger;
	}

	@Override
	protected void onDraw(Canvas canvas) {
		super.onDraw(canvas);

		StrokeCoach coach = this.coach;
		if (coach == null) {
			return;
		}

		Context context = getContext();
		float pad = Ui.dp(context, 12);
		float gap = Ui.dp(context, 6);
		float left = getPaddingLeft() + pad;
		float right = getWidth() - getPaddingRight() - pad;
		float top = getPaddingTop() + pad;
		float bottom = getHeight() - getPaddingBottom() - pad;

		StrokeCoach.Stroke target = coach.getIdeal();

		// overline
		float y = top + overline.getTextSize() * 0.8f;
		canvas.drawText(title, left, y, overline);
		String where;
		float progress;
		if (target == null) {
			where = calibrating;
			progress = coach.getCalibrated() / (float) coach.getCalibrationTotal();
		} else {
			where = context.getString(R.string.stroke_coach_block, coach.getBlocks() + 1, coach.getInBlock(), coach.getBlock()).toUpperCase(Locale.getDefault());
			progress = coach.getInBlock() / (float) coach.getBlock();
		}
		overline.setTextAlign(Paint.Align.RIGHT);
		canvas.drawText(where, right, y, overline);
		overline.setTextAlign(Paint.Align.LEFT);

		// big number and the values against the ideal
		y += gap + big.getTextSize() * 0.75f;
		String number;
		int color;
		if (target == null) {
			number = coach.getCalibrated() + "/" + coach.getCalibrationTotal();
			color = text;
		} else if (coach.getLastScore() >= 0) {
			number = coach.getLastScore() + "%";
			color = scoreColor(coach.getLastScore());
		} else {
			number = "–";
			color = muted;
		}
		big.setColor(color);
		canvas.drawText(number, left, y, big);

		StrokeCoach.Stroke last = coach.getLastStroke();
		float columns = Math.max(left + big.measureText("100%") + Ui.dp(context, 12), left + (right - left) * 0.42f);
		float width = (right - columns) / 3;
		String[] labels = {watts, meters, rate};
		for (int c = 0; c < 3; c++) {
			float x = columns + width * (c + 0.5f);
			float actual = 0, wanted = 0, tolerance = 0.25f;
			String format = "%.0f";
			if (last != null) {
				actual = c == 0 ? last.power : (c == 1 ? last.length : last.rate);
			}
			if (target != null) {
				wanted = c == 0 ? target.power : (c == 1 ? target.length : target.rate);
			}
			if (c == 1) {
				format = "%.1f";
				tolerance = 0.15f;
			} else if (c == 2) {
				tolerance = wanted > 0 ? 4f / wanted : 0.2f;
			}

			value.setColor(last == null ? muted : (target == null ? text : closeColor(actual, wanted, tolerance)));
			float valueLine = y - Ui.dp(context, 12);
			canvas.drawText(last == null ? "–" : String.format(Locale.getDefault(), format, actual), x, valueLine, value);

			small.setTextAlign(Paint.Align.CENTER);
			small.setColor(muted);
			String under = target == null ? labels[c] : ideal + " " + String.format(Locale.getDefault(), format, wanted) + " " + labels[c];
			canvas.drawText(under, x, valueLine + small.getTextSize() + Ui.dp(context, 3), small);
			small.setTextAlign(Paint.Align.LEFT);
		}

		// each stage of the drive against the ideal
		y += gap + small.getTextSize() + Ui.dp(context, 4);
		float[] ratios = coach.getLastStages();
		float stageWidth = (right - left) / stages.length;
		for (int s = 0; s < stages.length; s++) {
			float x = left + stageWidth * s;
			small.setColor(muted);
			canvas.drawText(stages[s], x, y, small);
			String percent = ratios == null ? "–" : Math.round(ratios[s] * 100) + "%";
			small.setColor(ratios == null ? muted : stageColor(ratios[s]));
			small.setFakeBoldText(true);
			canvas.drawText(" " + percent, x + small.measureText(stages[s]), y, small);
			small.setFakeBoldText(false);
		}

		// progress bar at the bottom
		float barHeight = Ui.dp(context, 6);
		float barTop = bottom - barHeight;
		rect.set(left, barTop, right, bottom);
		canvas.drawRoundRect(rect, barHeight / 2, barHeight / 2, track);
		if (progress > 0) {
			rect.set(left, barTop, left + (right - left) * Math.min(1, progress), bottom);
			canvas.drawRoundRect(rect, barHeight / 2, barHeight / 2, bar);
		}

		// summary above the bar, the tip above that
		float summary = barTop - gap;
		String status;
		if (target == null) {
			status = calibratingHint;
		} else {
			StringBuilder builder = new StringBuilder();
			if (coach.getBlockAverage() >= 0) {
				builder.append(context.getString(R.string.stroke_coach_average, coach.getBlockAverage()));
			}
			if (coach.getLastBlock() >= 0) {
				if (builder.length() > 0) {
					builder.append("  ·  ");
				}
				builder.append(context.getString(R.string.stroke_coach_last, coach.getLastBlock()));
				builder.append("  ·  ");
				builder.append(context.getString(R.string.stroke_coach_best, coach.getBestBlock()));
			}
			status = builder.toString();
		}
		small.setColor(muted);
		canvas.drawText(status, left, summary, small);

		StrokeCoach.Tip tip = coach.getLastTip();
		if (target != null && tip != null) {
			small.setColor(accent);
			small.setFakeBoldText(true);
			String line = tips[tip.ordinal()];
			float room = right - left;
			while (line.length() > 4 && small.measureText(line) > room) {
				line = line.substring(0, line.length() - 2) + "…";
			}
			canvas.drawText(line, left, summary - small.getTextSize() - Ui.dp(context, 4), small);
			small.setFakeBoldText(false);
		}
	}

	private int stageColor(float ratio) {
		if (ratio >= 0.95f) {
			return good;
		} else if (ratio >= StrokeCoach.WEAK_STAGE) {
			return accent;
		}
		return danger;
	}
}
