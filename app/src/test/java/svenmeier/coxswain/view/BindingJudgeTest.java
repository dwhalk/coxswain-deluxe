package svenmeier.coxswain.view;

import org.junit.Test;

import svenmeier.coxswain.R;

import static org.junit.Assert.assertEquals;

public class BindingJudgeTest {

	@Test
	public void strokeRate() {
		assertEquals(R.attr.binding_limit_low, BindingView.judge(20, 24, BindingView.STROKE_RATE_TOLERANCE));
		assertEquals(R.attr.binding_limit_ok, BindingView.judge(23, 24, BindingView.STROKE_RATE_TOLERANCE));
		assertEquals(R.attr.binding_limit_ok, BindingView.judge(24, 24, BindingView.STROKE_RATE_TOLERANCE));
		assertEquals(R.attr.binding_limit_ok, BindingView.judge(25, 24, BindingView.STROKE_RATE_TOLERANCE));
		assertEquals(R.attr.binding_limit_high, BindingView.judge(27, 24, BindingView.STROKE_RATE_TOLERANCE));
	}

	@Test
	public void split() {
		// split seconds compared reversed: target 120s (2:00)
		assertEquals(R.attr.binding_limit_low, BindingView.judge(120, 125, BindingView.SPLIT_TOLERANCE));
		assertEquals(R.attr.binding_limit_ok, BindingView.judge(120, 121, BindingView.SPLIT_TOLERANCE));
		assertEquals(R.attr.binding_limit_high, BindingView.judge(120, 115, BindingView.SPLIT_TOLERANCE));
	}
}
