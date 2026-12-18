/*
 * Copyright 2015 Sven Meier
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package svenmeier.coxswain;

import android.content.Intent;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;

import com.google.android.material.bottomnavigation.BottomNavigationView;

import svenmeier.coxswain.gym.Program;
import svenmeier.coxswain.io.ImportIntention;
import svenmeier.coxswain.view.HomeFragment;
import svenmeier.coxswain.view.PerformanceFragment;
import svenmeier.coxswain.view.ProfileFragment;
import svenmeier.coxswain.view.WorkoutsFragment;

/**
 * Home, History, Stats and Profile in a bottom navigation.
 */
public class MainActivity extends AbstractActivity {

    public static String TAG = "coxswain";

    private static final int REQUEST_IMPORT = 42;

    private static final String STATE_TAB = "tab";

    private static final int[] TABS = {R.id.nav_home, R.id.nav_history, R.id.nav_stats, R.id.nav_profile};

    private Gym gym;

    private BottomNavigationView navigation;

    private View appBar;

    private ViewGroup programView;

    private TextView programNameView;

    private TextView programCurrentView;

    private Gym.Listener listener;

    private int tab = R.id.nav_home;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getSupportFragmentManager().registerFragmentLifecycleCallbacks(new androidx.fragment.app.FragmentManager.FragmentLifecycleCallbacks() {
            @Override
            public void onFragmentViewCreated(@NonNull androidx.fragment.app.FragmentManager fm, @NonNull androidx.fragment.app.Fragment f, @NonNull View v, Bundle savedInstanceState) {
                Diagnostics.log(f.getClass().getSimpleName() + " view created");
            }

            @Override
            public void onFragmentResumed(@NonNull androidx.fragment.app.FragmentManager fm, @NonNull androidx.fragment.app.Fragment f) {
                Diagnostics.log(f.getClass().getSimpleName() + " resumed");
            }
        }, true);

        gym = Gym.instance(this);

        setContentView(R.layout.layout_main);

        appBar = findViewById(R.id.main_appbar);

        navigation = findViewById(R.id.main_nav);
        navigation.setOnNavigationItemSelectedListener(new BottomNavigationView.OnNavigationItemSelectedListener() {
            @Override
            public boolean onNavigationItemSelected(@NonNull MenuItem item) {
                showTab(item.getItemId());
                return true;
            }
        });
        navigation.setOnNavigationItemReselectedListener(new BottomNavigationView.OnNavigationItemReselectedListener() {
            @Override
            public void onNavigationItemReselected(@NonNull MenuItem item) {
            }
        });

        if (savedInstanceState != null) {
            tab = savedInstanceState.getInt(STATE_TAB, R.id.nav_home);
        }
        showTab(tab);
        navigation.setSelectedItemId(tab);

        programView = findViewById(R.id.main_program);
        programView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                WorkoutActivity.restart(MainActivity.this);
            }
        });

        programNameView = findViewById(R.id.main_program_name);
        programCurrentView = findViewById(R.id.main_program_current);

        findViewById(R.id.main_current_stop).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Gym.instance(MainActivity.this).deselect();
            }
        });

        onNewIntent(getIntent());
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);

        outState.putInt(STATE_TAB, tab);
    }

    private Fragment createTab(int id) {
        if (id == R.id.nav_history) {
            return new WorkoutsFragment();
        } else if (id == R.id.nav_stats) {
            return new PerformanceFragment();
        } else if (id == R.id.nav_profile) {
            return new ProfileFragment();
        } else {
            return new HomeFragment();
        }
    }

    /**
     * Show one of the tabs, keeping the others alive but hidden.
     */
    private void showTab(int id) {
        Diagnostics.log("show tab " + getResources().getResourceEntryName(id));
        this.tab = id;

        svenmeier.coxswain.analytics.Analytics.get(this).screen(svenmeier.coxswain.analytics.Screens.ofTab(id));
        if (id == R.id.nav_history) {
            svenmeier.coxswain.analytics.Analytics.get(this).track("Workout History Viewed");
        }

        FragmentManager manager = getSupportFragmentManager();
        FragmentTransaction transaction = manager.beginTransaction();
        for (int other : TABS) {
            String tag = "tab" + other;
            Fragment fragment = manager.findFragmentByTag(tag);
            if (other == id) {
                if (fragment == null) {
                    transaction.add(R.id.main_content, createTab(other), tag);
                } else {
                    transaction.show(fragment);
                }
            } else if (fragment != null) {
                transaction.hide(fragment);
            }
        }
        transaction.commitNowAllowingStateLoss();

        // home and profile have their own header
        boolean toolbar = (id == R.id.nav_history);
        appBar.setVisibility(toolbar ? View.VISIBLE : View.GONE);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(id == R.id.nav_history ? R.string.nav_history : R.string.nav_stats);
        }
        invalidateOptionsMenu();
    }

    public void selectTab(int id) {
        navigation.setSelectedItemId(id);
    }

    @Override
    protected void onResume() {
        super.onResume();

        listener = new Gym.Listener() {
            @Override
            public void changed(Object scope) {
                if (scope == null) {
                    updateProgram();
                }
            }
        };
        listener.changed(null);
        gym.addListener(listener);
    }

    @Override
    protected void onPause() {
        super.onPause();

        gym.removeListener(listener);
    }

    private void updateProgram() {
        Program program = gym.program;
        if (program == null) {
            programView.setVisibility(View.GONE);
        } else {
            programView.setVisibility(View.VISIBLE);

            programNameView.setText(program.name.get());

            String description = getString(R.string.main_waiting_for_stroke);
            if (gym.progress != null) {
                description = gym.progress.describe();
                if (description.isEmpty()) {
                    description = getString(R.string.main_rowing);
                }
            }
            programCurrentView.setText(description);
        }
    }

    /**
     * Check whether the intent contains a {@link UsbDevice}, and pass it to {@link GymService}.
     *
     * @param intent possible USB device connect
     */
    private boolean checkUsbDevice(Intent intent) {
        if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(intent.getAction())) {
            UsbDevice device = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
            if (device != null) {
                GymService.start(this, device);

                if (gym.program == null) {
                    if (navigation != null) {
                        // views are already created, so switch to home
                        selectTab(R.id.nav_home);
                    }
                    // try to unlock device - has no effect if this activity is already running :/
                    getWindow().addFlags(WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON |
                            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED |
                            WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
                } else {
                    // program is already selected so restart workout
                    WorkoutActivity.start(this);
                }
            }

            return true;
        }

        return false;
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);

        checkUsbDevice(intent);

        new ImportIntention(this).onIntent(intent);

        // consume intent
        intent.setAction(null);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == REQUEST_IMPORT && data != null) {
            // data intent does not have an action
            new ImportIntention(this).importFrom(data.getData());
        }
    }

    /**
     * The actions of the former main menu, reachable from Home's menu and from Profile.
     */
    public void openSettings() {
        startActivity(SettingsActivity.createIntent(this));
    }

    public void importFile() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("*/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);

        try {
            startActivityForResult(Intent.createChooser(intent, getString(R.string.action_import)), REQUEST_IMPORT);
        } catch (android.content.ActivityNotFoundException ex) {
            Toast.makeText(this, getString(R.string.import_chooser), Toast.LENGTH_LONG).show();
        }
    }

    public void connectBluetooth() {
        GymService.start(this, GymService.CONNECTOR_BLUETOOTH);
    }

    public void connectMock() {
        GymService.start(this, GymService.CONNECTOR_MOCK);
    }

    public void openHelp() {
        Intent browser = new Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.help_url)));
        startActivity(browser);
    }
}
