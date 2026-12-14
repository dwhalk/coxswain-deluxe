package svenmeier.coxswain;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;

import propoid.util.content.Preference;
import svenmeier.coxswain.view.ValueBinding;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class WorkoutBindingTest {

	@Test
	public void savedTilesShowSplitAndCalories() {
		Context context = RuntimeEnvironment.getApplication();
		Preference<ValueBinding> free = Preference.getEnum(context, ValueBinding.class, R.string.preference_workout_binding);
		Preference<ValueBinding> pace = Preference.getEnum(context, ValueBinding.class, R.string.preference_workout_binding_pace);
		free.setList(new ArrayList<>(Arrays.asList(ValueBinding.DURATION, ValueBinding.SPEED, ValueBinding.PULSE)));
		pace.setList(new ArrayList<>(Arrays.asList(ValueBinding.ENERGY, ValueBinding.SPEED)));

		WorkoutActivity.splitAndCalories(context);

		assertEquals(Arrays.asList(ValueBinding.DURATION, ValueBinding.SPLIT, ValueBinding.PULSE, ValueBinding.ENERGY), free.getList());
		assertEquals(Arrays.asList(ValueBinding.ENERGY, ValueBinding.SPLIT), pace.getList());

		// only once: speed chosen again afterwards stays
		free.setList(new ArrayList<>(Arrays.asList(ValueBinding.SPEED)));
		WorkoutActivity.splitAndCalories(context);
		assertEquals(Arrays.asList(ValueBinding.SPEED), free.getList());
	}

	@Test
	public void nothingSaved() {
		Context context = RuntimeEnvironment.getApplication();

		WorkoutActivity.splitAndCalories(context);

		assertTrue(Preference.getEnum(context, ValueBinding.class, R.string.preference_workout_binding).getList().isEmpty());
	}
}
