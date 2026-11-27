/*
 * Copyright (C) 2017 The Android Open Source Project
 * Copyright (C) 2023 The LineageOS Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License
 */

package com.android.dialer.main.impl;

import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import com.android.dialer.R;
import com.android.dialer.blockreportspam.ShowBlockReportSpamDialogReceiver;
import com.android.dialer.common.LogUtil;
import com.android.dialer.main.MainActivityPeer;
import com.android.dialer.telecom.TelecomUtil;
import com.android.dialer.util.TransactionSafeActivity;

/** This is the main activity for dialer. It hosts favorites, call log, search, dialpad, etc... */
// TODO(calderwoodra): Do not extend TransactionSafeActivity after new SpeedDial is launched
public class MainActivity extends TransactionSafeActivity
    implements MainActivityPeer.PeerSupplier {

  private static int lastRecreatedForNightMode = -1;

  private MainActivityPeer activePeer;
  private Configuration appliedConfig;
  private int appliedNightMode;

  /**
   * {@link android.content.BroadcastReceiver} that shows a dialog to block a number and/or report
   * it as spam when notified.
   */
  private ShowBlockReportSpamDialogReceiver showBlockReportSpamDialogReceiver;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    if (AppCompatDelegate.getDefaultNightMode() != AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM) {
      AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }
    setTheme(R.style.MainActivityTheme);
    super.onCreate(savedInstanceState);
    appliedConfig = new Configuration(getResources().getConfiguration());
    appliedNightMode = appliedConfig.uiMode & Configuration.UI_MODE_NIGHT_MASK;
    if (lastRecreatedForNightMode == appliedNightMode) {
      lastRecreatedForNightMode = -1;
    }
    LogUtil.enterBlock("MainActivity.onCreate");

    activePeer = new OldMainActivityPeer(this);
    activePeer.onActivityCreate(savedInstanceState);

    showBlockReportSpamDialogReceiver =
        new ShowBlockReportSpamDialogReceiver(getSupportFragmentManager());
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    setIntent(intent);
    activePeer.onNewIntent(intent);
  }

  @Override
  public void onConfigurationChanged(@NonNull Configuration newConfig) {
    super.onConfigurationChanged(newConfig);
    if (appliedConfig != null
        && (appliedConfig.diff(newConfig)
                & (ActivityInfo.CONFIG_UI_MODE | ActivityInfo.CONFIG_ASSETS_PATHS))
            != 0) {
      lastRecreatedForNightMode = newConfig.uiMode & Configuration.UI_MODE_NIGHT_MASK;
      recreate();
    }
  }

  @Override
  protected void onResume() {
    super.onResume();

    int appNightMode =
        getApplicationContext().getResources().getConfiguration().uiMode
            & Configuration.UI_MODE_NIGHT_MASK;
    int currentNightMode =
        getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
    int targetNightMode = appNightMode != appliedNightMode ? appNightMode : currentNightMode;
    if (targetNightMode != appliedNightMode && lastRecreatedForNightMode != targetNightMode) {
      lastRecreatedForNightMode = targetNightMode;
      recreate();
      return;
    }

    if (!TelecomUtil.isDefaultDialer(this)) {
      startActivity(new Intent(this, DefaultDialerActivity.class));
      return;
    }

    activePeer.onActivityResume();

    LocalBroadcastManager.getInstance(this)
        .registerReceiver(
            showBlockReportSpamDialogReceiver, ShowBlockReportSpamDialogReceiver.getIntentFilter());
  }

  @Override
  protected void onUserLeaveHint() {
    super.onUserLeaveHint();
    activePeer.onUserLeaveHint();
  }

  @Override
  protected void onPause() {
    super.onPause();
    activePeer.onActivityPause();

    LocalBroadcastManager.getInstance(this).unregisterReceiver(showBlockReportSpamDialogReceiver);
  }

  @Override
  protected void onStop() {
    super.onStop();
    activePeer.onActivityStop();
  }

  @Override
  protected void onSaveInstanceState(@NonNull Bundle bundle) {
    super.onSaveInstanceState(bundle);
    activePeer.onSaveInstanceState(bundle);
  }

  @Override
  public void onBackPressed() {
    if (activePeer.onBackPressed()) {
      return;
    }
    super.onBackPressed();
  }

  @Override
  public MainActivityPeer getPeer() {
    return activePeer;
  }
}
