/*
 * Copyright (C) 2018 The Android Open Source Project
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

package com.android.dialer.main.impl.bottomnav;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.LinearLayout;

import androidx.annotation.IntDef;
import androidx.annotation.Nullable;

import com.android.dialer.R;
import com.android.dialer.common.Assert;
import com.android.dialer.common.LogUtil;
import com.android.dialer.main.impl.MainActivity;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.ArrayList;
import java.util.List;

/** Floating 3-up pill bottom toolbar for {@link MainActivity}. */
public final class BottomNavBar extends LinearLayout {

  /** Index for each tab in the bottom nav. */
  @Retention(RetentionPolicy.SOURCE)
  @IntDef({
    TabIndex.NONE,
    TabIndex.SPEED_DIAL,
    TabIndex.CALL_LOG,
    TabIndex.CONTACTS,
    TabIndex.VOICEMAIL,
  })
  public @interface TabIndex {
    int NONE = -1;
    int SPEED_DIAL = 0;
    int CALL_LOG = 1;
    int CONTACTS = 2;
    int VOICEMAIL = 3;
  }

  private final List<OnBottomNavTabSelectedListener> listeners = new ArrayList<>();

  private BottomNavItem homeTab;
  private BottomNavItem contactsTab;
  private BottomNavItem keypadTab;
  private BottomNavItem voicemailTab;
  private @TabIndex int selectedTab = TabIndex.NONE;

  public BottomNavBar(Context context, @Nullable AttributeSet attrs) {
    super(context, attrs);
  }

  @Override
  protected void onFinishInflate() {
    super.onFinishInflate();
    homeTab = findViewById(R.id.home_tab);
    contactsTab = findViewById(R.id.contacts_tab);
    keypadTab = findViewById(R.id.keypad_tab);
    voicemailTab = findViewById(R.id.voicemail_tab);

    homeTab.setup(
        R.string.main_activity_label,
        R.drawable.quantum_ic_call_vd_theme_24,
        R.drawable.quantum_ic_call_vd_theme_24);
    contactsTab.setup(
        R.string.tab_all_contacts,
        R.drawable.ic_contacts_app_24,
        R.drawable.ic_contacts_app_24);
    keypadTab.setup(
        R.string.dialpad_button_content_description,
        R.drawable.quantum_ic_dialpad_vd_theme_24,
        R.drawable.quantum_ic_dialpad_vd_theme_24);
    voicemailTab.setup(
        R.string.tab_title_voicemail,
        R.drawable.quantum_ic_voicemail_vd_theme_24,
        R.drawable.quantum_ic_voicemail_vd_theme_24);

    homeTab.setOnClickListener(v -> selectTab(TabIndex.SPEED_DIAL));
    contactsTab.setOnClickListener(v -> selectTab(TabIndex.CONTACTS));
    keypadTab.setOnClickListener(v -> notifyKeypadSelected());
    voicemailTab.setOnClickListener(v -> selectTab(TabIndex.VOICEMAIL));
    keypadTab.setSelected(false);
  }

  private void setSelected(View view) {
    homeTab.setSelected(view == homeTab);
    contactsTab.setSelected(view == contactsTab);
    keypadTab.setSelected(false);
    voicemailTab.setSelected(view == voicemailTab);
  }

  /**
   * Select tab for user and non-user click.
   *
   * @param tab {@link TabIndex}
   */
  public void selectTab(@TabIndex int tab) {
    if (tab == TabIndex.SPEED_DIAL || tab == TabIndex.CALL_LOG) {
      selectedTab = TabIndex.SPEED_DIAL;
      setSelected(homeTab);
    } else if (tab == TabIndex.CONTACTS) {
      selectedTab = TabIndex.CONTACTS;
      setSelected(contactsTab);
    } else if (tab == TabIndex.VOICEMAIL) {
      selectedTab = TabIndex.VOICEMAIL;
      setSelected(voicemailTab);
    } else {
      throw new IllegalStateException("Invalid tab: " + tab);
    }

    updateListeners(selectedTab);
  }

  /**
   * Displays or hides the voicemail tab.
   *
   * <p>In the event that the voicemail tab was earlier visible but is now no longer visible, we
   * move to the Home tab.
   *
   * @param showTab whether to hide or show the voicemail
   */
  public void showVoicemail(boolean showTab) {
    LogUtil.i("OldMainActivityPeer.showVoicemail", "showing Tab:%b", showTab);
    int voicemailPreviousVisibility = voicemailTab.getVisibility();
    voicemailTab.setVisibility(showTab ? View.VISIBLE : View.GONE);
    int voicemailCurrentVisibility = voicemailTab.getVisibility();

    if (voicemailPreviousVisibility != voicemailCurrentVisibility
        && voicemailPreviousVisibility == View.VISIBLE
        && getSelectedTab() == TabIndex.VOICEMAIL) {
      LogUtil.i("OldMainActivityPeer.showVoicemail", "hid VM tab and moved to Home tab");
      selectTab(TabIndex.SPEED_DIAL);
    }
  }

  public void setNotificationCount(@TabIndex int tab, int count) {
    if (tab == TabIndex.SPEED_DIAL || tab == TabIndex.CALL_LOG) {
      homeTab.setNotificationCount(count);
    } else if (tab == TabIndex.CONTACTS) {
      // Contacts is accessed outside the 3-up pill bar; no badge to update here.
    } else if (tab == TabIndex.VOICEMAIL) {
      voicemailTab.setNotificationCount(count);
    } else {
      throw new IllegalStateException("Invalid tab: " + tab);
    }
  }

  public void addOnTabSelectedListener(OnBottomNavTabSelectedListener listener) {
    listeners.add(listener);
  }

  private void notifyKeypadSelected() {
    for (OnBottomNavTabSelectedListener listener : listeners) {
      listener.onKeypadSelected();
    }
  }

  private void updateListeners(@TabIndex int tabIndex) {
    for (OnBottomNavTabSelectedListener listener : listeners) {
      switch (tabIndex) {
        case TabIndex.SPEED_DIAL:
          listener.onSpeedDialSelected();
          break;
        case TabIndex.CALL_LOG:
          listener.onCallLogSelected();
          break;
        case TabIndex.CONTACTS:
          listener.onContactsSelected();
          break;
        case TabIndex.VOICEMAIL:
          listener.onVoicemailSelected();
          break;
        default:
          throw Assert.createIllegalStateFailException("Invalid tab: " + tabIndex);
      }
    }
  }

  @TabIndex
  public int getSelectedTab() {
    return selectedTab;
  }

  /** Listener for bottom nav tab's on click events. */
  public interface OnBottomNavTabSelectedListener {

    /** Home (Favorites + Calls) tab was clicked. */
    void onSpeedDialSelected();

    /** Call Log tab was clicked. */
    void onCallLogSelected();

    /** Contacts tab was clicked. */
    void onContactsSelected();

    /** Voicemail tab was clicked. */
    void onVoicemailSelected();

    /** Keypad button in the floating pill was clicked. */
    default void onKeypadSelected() {}
  }
}
