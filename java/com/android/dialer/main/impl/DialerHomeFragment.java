/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.dialer.main.impl;

import android.os.Bundle;
import android.provider.CallLog.Calls;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;

import com.android.dialer.R;
import com.android.dialer.app.calllog.CallLogFragment;
import com.android.dialer.database.CallLogQueryHandler;
import com.android.dialer.speeddial.SpeedDialFragment;

/**
 * Unified Dialer Home fragment combining circular Favorites at the top with a rounded-top Calls
 * sheet below.
 */
public class DialerHomeFragment extends Fragment implements SpeedDialFragment.FavoritesHost {

  private static final String TAG_FAVORITES = "home_favorites";
  private static final String TAG_CALLS = "home_calls";

  private static final int MENU_FILTER_ALL = 1;
  private static final int MENU_FILTER_MISSED = 2;
  private static final int MENU_FILTER_INCOMING = 3;
  private static final int MENU_FILTER_OUTGOING = 4;

  private View favoritesContainer;
  private TextView filterLabel;
  private ImageButton filterButton;

  public static DialerHomeFragment newInstance() {
    return new DialerHomeFragment();
  }

  @Nullable
  @Override
  public View onCreateView(
      @NonNull LayoutInflater inflater,
      @Nullable ViewGroup container,
      @Nullable Bundle savedInstanceState) {
    return inflater.inflate(R.layout.fragment_dialer_home, container, false);
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
    super.onViewCreated(view, savedInstanceState);
    favoritesContainer = view.findViewById(R.id.home_favorites_container);
    filterLabel = view.findViewById(R.id.calls_filter_label);
    filterButton = view.findViewById(R.id.calls_filter_button);

    FragmentManager childFm = getChildFragmentManager();
    if (childFm.findFragmentByTag(TAG_FAVORITES) == null) {
      childFm
          .beginTransaction()
          .replace(R.id.home_favorites_container, SpeedDialFragment.newHomeInstance(), TAG_FAVORITES)
          .commit();
    }
    if (childFm.findFragmentByTag(TAG_CALLS) == null) {
      childFm
          .beginTransaction()
          .replace(R.id.home_calls_container, new CallLogFragment(), TAG_CALLS)
          .commit();
    }

    filterButton.setOnClickListener(v -> showFilterMenu());
    updateFilterLabel(getCurrentFilterType());
  }

  @Override
  public void setFavoritesVisible(boolean visible) {
    if (favoritesContainer != null) {
      favoritesContainer.setVisibility(visible ? View.VISIBLE : View.GONE);
    }
  }

  private int getCurrentFilterType() {
    CallLogFragment callLog = getCallLogFragment();
    return callLog != null ? callLog.getCallTypeFilter() : CallLogQueryHandler.CALL_TYPE_ALL;
  }

  @Nullable
  private CallLogFragment getCallLogFragment() {
    Fragment fragment = getChildFragmentManager().findFragmentByTag(TAG_CALLS);
    return fragment instanceof CallLogFragment ? (CallLogFragment) fragment : null;
  }

  private void showFilterMenu() {
    PopupMenu popup = new PopupMenu(requireContext(), filterButton);
    Menu menu = popup.getMenu();
    menu.add(Menu.NONE, MENU_FILTER_ALL, 0, R.string.dialer_calls_filter_all);
    menu.add(Menu.NONE, MENU_FILTER_MISSED, 1, R.string.dialer_calls_filter_missed);
    menu.add(Menu.NONE, MENU_FILTER_INCOMING, 2, R.string.dialer_calls_filter_incoming);
    menu.add(Menu.NONE, MENU_FILTER_OUTGOING, 3, R.string.dialer_calls_filter_outgoing);

    popup.setOnMenuItemClickListener(
        item -> {
          int filterType;
          switch (item.getItemId()) {
            case MENU_FILTER_MISSED:
              filterType = Calls.MISSED_TYPE;
              break;
            case MENU_FILTER_INCOMING:
              filterType = Calls.INCOMING_TYPE;
              break;
            case MENU_FILTER_OUTGOING:
              filterType = Calls.OUTGOING_TYPE;
              break;
            case MENU_FILTER_ALL:
            default:
              filterType = CallLogQueryHandler.CALL_TYPE_ALL;
              break;
          }
          CallLogFragment callLog = getCallLogFragment();
          if (callLog != null) {
            callLog.setCallTypeFilter(filterType);
          }
          updateFilterLabel(filterType);
          return true;
        });
    popup.show();
  }

  private void updateFilterLabel(int filterType) {
    if (filterLabel == null) {
      return;
    }
    if (filterType == Calls.MISSED_TYPE) {
      filterLabel.setText(R.string.dialer_calls_filter_missed_label);
      filterLabel.setVisibility(View.VISIBLE);
    } else if (filterType == Calls.INCOMING_TYPE) {
      filterLabel.setText(R.string.dialer_calls_filter_incoming_label);
      filterLabel.setVisibility(View.VISIBLE);
    } else if (filterType == Calls.OUTGOING_TYPE) {
      filterLabel.setText(R.string.dialer_calls_filter_outgoing_label);
      filterLabel.setVisibility(View.VISIBLE);
    } else {
      filterLabel.setVisibility(View.GONE);
    }
  }
}
