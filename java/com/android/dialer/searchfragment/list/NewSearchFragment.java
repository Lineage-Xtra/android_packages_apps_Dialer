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

package com.android.dialer.searchfragment.list;

import static android.Manifest.permission.ACCESS_FINE_LOCATION;

import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.CallLog.Calls;
import android.provider.ContactsContract.CommonDataKinds.Email;
import android.telephony.PhoneNumberUtils;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.View.OnTouchListener;
import android.view.ViewGroup;
import android.view.animation.Interpolator;
import android.widget.FrameLayout;
import android.widget.FrameLayout.LayoutParams;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.loader.app.LoaderManager;
import androidx.loader.content.Loader;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.android.contacts.common.extensions.PhoneDirectoryExtenderAccessor;
import com.android.dialer.R;
import com.android.dialer.animation.AnimUtils;
import com.android.dialer.app.calllog.CallLogActivity;
import com.android.dialer.calldetails.CallDetailsEntries;
import com.android.dialer.calldetails.CallDetailsEntries.CallDetailsEntry;
import com.android.dialer.calldetails.OldCallDetailsActivity;
import com.android.dialer.callintent.CallInitiationType;
import com.android.dialer.callintent.CallIntentBuilder;
import com.android.dialer.callintent.CallSpecificAppData;
import com.android.dialer.common.Assert;
import com.android.dialer.common.FragmentUtils;
import com.android.dialer.common.LogUtil;
import com.android.dialer.common.concurrent.DialerExecutorComponent;
import com.android.dialer.common.concurrent.ThreadUtil;
import com.android.dialer.dialercontact.DialerContact;
import com.android.dialer.lettertile.LetterTileDrawable;
import com.android.dialer.precall.PreCall;
import com.android.dialer.searchfragment.common.RowClickListener;
import com.android.dialer.searchfragment.common.SearchCursor;
import com.android.dialer.searchfragment.common.SearchScope;
import com.android.dialer.searchfragment.cp2.SearchContactsCursorLoader;
import com.android.dialer.searchfragment.directories.DirectoriesCursorLoader;
import com.android.dialer.searchfragment.directories.DirectoriesCursorLoader.Directory;
import com.android.dialer.searchfragment.directories.DirectoryContactsCursorLoader;
import com.android.dialer.searchfragment.list.SearchActionViewHolder.Action;
import com.android.dialer.searchfragment.nearbyplaces.NearbyPlacesCursorLoader;
import com.android.dialer.util.CallUtil;
import com.android.dialer.util.DialerUtils;
import com.android.dialer.util.IntentUtil;
import com.android.dialer.util.PermissionsUtil;
import com.android.dialer.util.ViewUtil;
import com.android.dialer.widget.EmptyContentView;
import com.android.dialer.widget.EmptyContentView.OnEmptyViewActionButtonClickedListener;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Fragment used for searching contacts. */
public final class NewSearchFragment extends Fragment
    implements LoaderManager.LoaderCallbacks<Cursor>,
        OnEmptyViewActionButtonClickedListener,
        OnTouchListener,
        RowClickListener {

  // Since some of our queries can generate network requests, we should delay them until the user
  // stops typing to prevent generating too much network traffic.
  private static final int NETWORK_SEARCH_DELAY_MILLIS = 300;

  private static final String KEY_LOCATION_PROMPT_DISMISSED = "search_location_prompt_dismissed";

  private static final int CONTACTS_LOADER_ID = 0;
  private static final int NEARBY_PLACES_LOADER_ID = 1;

  // ID for the loader that loads info about all directories (local & remote).
  private static final int DIRECTORIES_LOADER_ID = 2;

  private static final int DIRECTORY_CONTACTS_LOADER_ID = 3;

  private static final String KEY_QUERY = "key_query";
  private static final String KEY_CALL_INITIATION_TYPE = "key_call_initiation_type";
  private static final String KEY_DIALPAD_OPEN = "key_dialpad_open";

  private EmptyContentView emptyContentView;
  private RecyclerView recyclerView;
  private SearchAdapter adapter;
  private String query;
  // Raw query number from dialpad, which may contain special character such as "+". This is used
  // for actions to add contact or send sms.
  private String rawNumber;
  private CallInitiationType.Type callInitiationType = CallInitiationType.Type.UNKNOWN_INITIATION;
  private @SearchScope int searchScope = SearchScope.NONE;
  private boolean dialpadOpen;

  // Information about all local & remote directories (including ID, display name, etc, but not
  // the contacts in them).
  private final List<Directory> directories = new ArrayList<>();
  private final Runnable loaderCp2ContactsRunnable =
      () -> {
        if (getHost() != null) {
          LoaderManager.getInstance(this).restartLoader(CONTACTS_LOADER_ID, null, this);
        }
      };
  private final Runnable loadNearbyPlacesRunnable =
      () -> {
        if (getHost() != null) {
          LoaderManager.getInstance(this).restartLoader(NEARBY_PLACES_LOADER_ID, null, this);
        }
      };
  private final Runnable loadDirectoryContactsRunnable =
      () -> {
        if (getHost() != null) {
          LoaderManager.getInstance(this).restartLoader(DIRECTORY_CONTACTS_LOADER_ID, null, this);
        }
      };
  private final Runnable capabilitiesUpdatedRunnable = () -> adapter.notifyDataSetChanged();

  private Runnable updatePositionRunnable;

  private final ActivityResultLauncher<String[]> contactPermissionLauncher =
          registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(),
                  grantResults -> {
            if (grantResults.size() >= 1 && grantResults.values().iterator().next()) {
              // Force a refresh of the data since we were missing the permission before this.
              emptyContentView.setVisibility(View.GONE);
              initLoaders();
            }
          });

  private final ActivityResultLauncher<String[]> locationPermissionLauncher =
          registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(),
                  grantResults -> {
            if (grantResults.size() >= 1 && grantResults.values().iterator().next()) {
              // Force a refresh of the data since we were missing the permission before this.
              loadNearbyPlacesCursor();
              adapter.hideLocationPermissionRequest();
            }
          });

  public static NewSearchFragment newInstance() {
    return new NewSearchFragment();
  }

  @Nullable
  @Override
  public View onCreateView(
      LayoutInflater inflater, @Nullable ViewGroup parent, @Nullable Bundle savedInstanceState) {
    View view = inflater.inflate(R.layout.fragment_search, parent, false);
    adapter = new SearchAdapter(getContext(), new SearchCursorManager(), this);
    adapter.setQuery(query, rawNumber);
    adapter.setSearchActions(getActions());
    showLocationPermission();
    emptyContentView = view.findViewById(R.id.empty_view);
    recyclerView = view.findViewById(R.id.recycler_view);
    recyclerView.setLayoutManager(new LinearLayoutManager(getContext()));
    recyclerView.setClipToPadding(false);
    recyclerView.setOnTouchListener(this);
    recyclerView.setAdapter(adapter);
    updateRecyclerBottomPadding();

    if (!PermissionsUtil.hasContactsReadPermissions(getContext())) {
      emptyContentView.setDescription(R.string.new_permission_no_search);
      emptyContentView.setActionLabel(R.string.permission_single_turn_on);
      emptyContentView.setActionClickedListener(this);
      emptyContentView.setImage(R.drawable.empty_contacts);
      emptyContentView.setVisibility(View.VISIBLE);
    } else {
      initLoaders();
    }

    if (savedInstanceState != null) {
      dialpadOpen = savedInstanceState.getBoolean(KEY_DIALPAD_OPEN, false);
      setQuery(
          savedInstanceState.getString(KEY_QUERY),
          CallInitiationType.Type.forNumber(savedInstanceState.getInt(KEY_CALL_INITIATION_TYPE)));
    }

    if (updatePositionRunnable != null) {
      ViewUtil.doOnPreDraw(view, false, updatePositionRunnable);
    }
    return view;
  }

  @Override
  public void onSaveInstanceState(Bundle outState) {
    super.onSaveInstanceState(outState);
    outState.putInt(KEY_CALL_INITIATION_TYPE, callInitiationType.getNumber());
    outState.putString(KEY_QUERY, query);
    outState.putBoolean(KEY_DIALPAD_OPEN, dialpadOpen);
  }

  private void initLoaders() {
    LoaderManager.getInstance(this).initLoader(CONTACTS_LOADER_ID, null, this);
    loadDirectoriesCursor();
  }

  @Override
  public Loader<Cursor> onCreateLoader(int id, Bundle bundle) {
    LogUtil.i("NewSearchFragment.onCreateLoader", "loading cursor: " + id);
    if (id == CONTACTS_LOADER_ID) {
      return new SearchContactsCursorLoader(
          getContext(),
          query,
          isRegularSearch(),
          searchScope == SearchScope.BIRTHDAYS,
          dialpadOpen && isRegularSearch());
    } else if (id == NEARBY_PLACES_LOADER_ID) {
      // Directories represent contact data sources on the device, but since nearby places aren't
      // stored on the device, they don't have a directory ID. We pass the list of all existing IDs
      // so that we can find one that doesn't collide.
      List<Long> directoryIds = new ArrayList<>();
      for (Directory directory : directories) {
        directoryIds.add(directory.getId());
      }
      return new NearbyPlacesCursorLoader(getContext(), query, directoryIds);
    } else if (id == DIRECTORIES_LOADER_ID) {
      return new DirectoriesCursorLoader(getContext());
    } else if (id == DIRECTORY_CONTACTS_LOADER_ID) {
      return new DirectoryContactsCursorLoader(getContext(), query, directories);
    } else {
      throw new IllegalStateException("Invalid loader id: " + id);
    }
  }

  @Override
  public void onLoadFinished(Loader<Cursor> loader, Cursor cursor) {
    LogUtil.i("NewSearchFragment.onLoadFinished", "Loader finished: " + loader);
    if (cursor != null
        && !(loader instanceof DirectoriesCursorLoader)
        && !(cursor instanceof SearchCursor)) {
      throw Assert.createIllegalStateFailException("Cursors must implement SearchCursor");
    }

    if (loader instanceof SearchContactsCursorLoader) {
      adapter.setContactsCursor((SearchCursor) cursor);

    } else if (loader instanceof NearbyPlacesCursorLoader) {
      adapter.setNearbyPlacesCursor((SearchCursor) cursor);

    } else if (loader instanceof DirectoryContactsCursorLoader) {
      adapter.setDirectoryContactsCursor((SearchCursor) cursor);

    } else if (loader instanceof DirectoriesCursorLoader) {
      directories.clear();
      directories.addAll(DirectoriesCursorLoader.toDirectories(cursor));
      loadNearbyPlacesCursor();
      loadDirectoryContactsCursors();

    } else {
      throw new IllegalStateException("Invalid loader: " + loader);
    }
  }

  @Override
  public void onLoaderReset(Loader<Cursor> loader) {
    LogUtil.i("NewSearchFragment.onLoaderReset", "Loader reset: " + loader);
    if (loader instanceof SearchContactsCursorLoader) {
      adapter.setContactsCursor(null);
    } else if (loader instanceof NearbyPlacesCursorLoader) {
      adapter.setNearbyPlacesCursor(null);
    } else if (loader instanceof DirectoryContactsCursorLoader) {
      adapter.setDirectoryContactsCursor(null);
    }
  }

  public void setDialpadOpen(boolean dialpadOpen) {
    this.dialpadOpen = dialpadOpen;
    updateRecyclerBottomPadding();
    if (adapter != null) {
      adapter.setSearchActions(getActions());
    }
  }

  private void updateRecyclerBottomPadding() {
    if (recyclerView == null || getContext() == null) {
      return;
    }
    int bottomPadding =
        dialpadOpen ? Math.round(420f * getResources().getDisplayMetrics().density) : 0;
    recyclerView.setPaddingRelative(
        recyclerView.getPaddingStart(),
        recyclerView.getPaddingTop(),
        recyclerView.getPaddingEnd(),
        bottomPadding);
  }

  public void setRawNumber(String rawNumber) {
    this.rawNumber = rawNumber;
  }

  public void setQuery(String query, CallInitiationType.Type callInitiationType) {
    this.query = query;
    this.callInitiationType = callInitiationType;
    if (adapter != null) {
      adapter.setQuery(query, rawNumber);
      adapter.setSearchActions(getActions());
      showLocationPermission();
      loadCp2ContactsCursor();
      loadNearbyPlacesCursor();
      loadDirectoryContactsCursors();
    }
  }

  public void setSearchScope(@SearchScope int scope) {
    this.searchScope = scope;
    if (adapter != null) {
      adapter.setSearchScope(scope);
      adapter.setSearchActions(getActions());
      if (isAdded()) {
        LoaderManager.getInstance(this).restartLoader(CONTACTS_LOADER_ID, null, this);
      }
    }
  }

  /** Returns true if the location permission was shown. */
  private boolean showLocationPermission() {
    if (adapter == null) {
      return false;
    }

    if (getContext() == null
        || PermissionsUtil.hasLocationPermissions(getContext())
        || !PhoneDirectoryExtenderAccessor.get(getContext()).isEnabled(getContext())
        || hasBeenDismissed()
        || !isRegularSearch()) {
      adapter.hideLocationPermissionRequest();
      return false;
    }

    adapter.showLocationPermissionRequest(
        v -> requestLocationPermission(), v -> dismissLocationPermission());
    return true;
  }

  /** Translate the search fragment and resize it to fit on the screen. */
  public void animatePosition(int start, int end, int duration) {
    // Called before the view is ready, prepare a runnable to run in onCreateView
    if (getView() == null) {
      updatePositionRunnable = () -> animatePosition(start, end, 0);
      return;
    }
    boolean slideUp = start > end;
    Interpolator interpolator = slideUp ? AnimUtils.EASE_IN : AnimUtils.EASE_OUT;
    int startHeight = getActivity().findViewById(android.R.id.content).getHeight();
    int endHeight = startHeight - (end - start);
    getView().setTranslationY(start);
    getView()
        .animate()
        .translationY(end)
        .setInterpolator(interpolator)
        .setDuration(duration)
        .setUpdateListener(
            animation -> setHeight(startHeight, endHeight, animation.getAnimatedFraction()));
    updatePositionRunnable = null;
  }

  private void setHeight(int start, int end, float percentage) {
    View view = getView();
    if (view == null) {
      return;
    }

    FrameLayout.LayoutParams params = (LayoutParams) view.getLayoutParams();
    params.height = (int) (start + (end - start) * percentage);
    view.setLayoutParams(params);
  }

  @Override
  public void onDestroy() {
    super.onDestroy();
    ThreadUtil.getUiThreadHandler().removeCallbacks(loaderCp2ContactsRunnable);
    ThreadUtil.getUiThreadHandler().removeCallbacks(loadNearbyPlacesRunnable);
    ThreadUtil.getUiThreadHandler().removeCallbacks(loadDirectoryContactsRunnable);
    ThreadUtil.getUiThreadHandler().removeCallbacks(capabilitiesUpdatedRunnable);
  }

  @Override
  public void onEmptyViewActionButtonClicked() {
    String[] deniedPermissions =
        PermissionsUtil.getPermissionsCurrentlyDenied(
            getContext(), PermissionsUtil.allContactsGroupPermissionsUsedInDialer);
    if (deniedPermissions.length > 0) {
      LogUtil.i(
          "NewSearchFragment.onEmptyViewActionButtonClicked",
          "Requesting permissions: " + Arrays.toString(deniedPermissions));
      FragmentUtils.getParentUnsafe(this, SearchFragmentListener.class).requestingPermission();
      contactPermissionLauncher.launch(deniedPermissions);
    }
  }

  /** Loads info about all directories (local & remote). */
  private void loadDirectoriesCursor() {
    LoaderManager.getInstance(this).initLoader(DIRECTORIES_LOADER_ID, null, this);
  }

  /**
   * Loads contacts stored in directories.
   *
   * <p>Should not be called before finishing loading info about all directories (local & remote).
   */
  private void loadDirectoryContactsCursors() {
    // Cancel existing load if one exists.
    ThreadUtil.getUiThreadHandler().removeCallbacks(loadDirectoryContactsRunnable);
    ThreadUtil.getUiThreadHandler()
        .postDelayed(loadDirectoryContactsRunnable, NETWORK_SEARCH_DELAY_MILLIS);
  }

  private void loadCp2ContactsCursor() {
    // Cancel existing load if one exists.
    ThreadUtil.getUiThreadHandler().removeCallbacks(loaderCp2ContactsRunnable);
    if (dialpadOpen && TextUtils.isEmpty(query) && getHost() != null) {
      LoaderManager.getInstance(this).restartLoader(CONTACTS_LOADER_ID, null, this);
      return;
    }
    ThreadUtil.getUiThreadHandler()
        .postDelayed(loaderCp2ContactsRunnable, NETWORK_SEARCH_DELAY_MILLIS);
  }

  /**
   * Loads nearby places.
   *
   * <p>Should not be called before finishing loading info about all directories (local and remote).
   */
  private void loadNearbyPlacesCursor() {
    // If we're requesting the location permission, don't load nearby places cursor.
    if (showLocationPermission()) {
      return;
    }

    // If the user dismissed the prompt without granting us the permission, don't load the cursor.
    if (getContext() == null || !PermissionsUtil.hasLocationPermissions(getContext())) {
      return;
    }

    // Cancel existing load if one exists.
    ThreadUtil.getUiThreadHandler().removeCallbacks(loadNearbyPlacesRunnable);

    // If nearby places is not enabled, do not try to load them.
    if (!PhoneDirectoryExtenderAccessor.get(getContext()).isEnabled(getContext())) {
      return;
    }
    ThreadUtil.getUiThreadHandler()
        .postDelayed(loadNearbyPlacesRunnable, NETWORK_SEARCH_DELAY_MILLIS);
  }

  private void requestLocationPermission() {
    Assert.checkArgument(
        !PermissionsUtil.hasPermission(getContext(), ACCESS_FINE_LOCATION),
        "attempted to request already granted location permission");
    String[] deniedPermissions =
        PermissionsUtil.getPermissionsCurrentlyDenied(
            getContext(), PermissionsUtil.allLocationGroupPermissionsUsedInDialer);
    FragmentUtils.getParentUnsafe(this, SearchFragmentListener.class).requestingPermission();
    locationPermissionLauncher.launch(deniedPermissions);
  }

  public void dismissLocationPermission() {
    PreferenceManager.getDefaultSharedPreferences(getContext())
        .edit()
        .putBoolean(KEY_LOCATION_PROMPT_DISMISSED, true)
        .apply();
    adapter.hideLocationPermissionRequest();
  }

  private boolean hasBeenDismissed() {
    return PreferenceManager.getDefaultSharedPreferences(getContext())
        .getBoolean(KEY_LOCATION_PROMPT_DISMISSED, false);
  }

  @Override
  public void onResume() {
    super.onResume();
    LoaderManager.getInstance(this).restartLoader(CONTACTS_LOADER_ID, null, this);
  }

  /**
   * Returns a list of search actions to be shown in the search results.
   *
   * <p>List will be empty if query is 1 or 0 characters or the query isn't from the Dialpad. For
   * the list of supported actions, see {@link SearchActionViewHolder.Action}.
   */
  private List<Integer> getActions() {
    if (isRegularSearch() && !dialpadOpen && searchScope == SearchScope.NONE) {
      if (TextUtils.isEmpty(query)) {
        return Arrays.asList(
            Action.CMD_START_CALL,
            Action.CMD_SEND_MESSAGE,
            Action.CMD_SEND_EMAIL,
            Action.CMD_EDIT_CONTACT,
            Action.CMD_BIRTHDAYS_THIS_MONTH);
      }
      String lower = query.toLowerCase(Locale.getDefault()).trim();
      if (lower.length() >= 2) {
        List<Integer> commandMatches = new ArrayList<>();
        if ("call".startsWith(lower) || "start call".startsWith(lower)) {
          commandMatches.add(Action.CMD_START_CALL);
        }
        if ("msg".startsWith(lower)
            || "message".startsWith(lower)
            || "send message".startsWith(lower)) {
          commandMatches.add(Action.CMD_SEND_MESSAGE);
        }
        if ("email".startsWith(lower) || "send email".startsWith(lower)) {
          commandMatches.add(Action.CMD_SEND_EMAIL);
        }
        if ("edit".startsWith(lower) || "edit contact".startsWith(lower)) {
          commandMatches.add(Action.CMD_EDIT_CONTACT);
        }
        if ("birthdays".startsWith(lower) || "birthdays this month".startsWith(lower)) {
          commandMatches.add(Action.CMD_BIRTHDAYS_THIS_MONTH);
        }
        if (!commandMatches.isEmpty() && !PhoneNumberUtils.isGlobalPhoneNumber(query)) {
          return commandMatches;
        }
      }
    }

    boolean isDialableNumber = PhoneNumberUtils.isGlobalPhoneNumber(query);
    boolean nonDialableQueryInRegularSearch = isRegularSearch() && !isDialableNumber;
    if (TextUtils.isEmpty(query) || query.length() == 1 || nonDialableQueryInRegularSearch) {
      return Collections.emptyList();
    }

    List<Integer> actions = new ArrayList<>();
    if (!isRegularSearch()) {
      actions.add(Action.CREATE_NEW_CONTACT);
      actions.add(Action.ADD_TO_CONTACT);
    }

    if (isRegularSearch() && isDialableNumber) {
      actions.add(Action.MAKE_VOICE_CALL);
    }

    actions.add(Action.SEND_SMS);
    if (CallUtil.isVideoEnabled(getContext())) {
      actions.add(Action.MAKE_VILTE_CALL);
    }

    return actions;
  }

  // Returns true if currently in Regular Search (as opposed to Dialpad Search).
  private boolean isRegularSearch() {
    return callInitiationType == CallInitiationType.Type.REGULAR_SEARCH;
  }

  @Override
  public boolean onTouch(View v, MotionEvent event) {
    if (event.getAction() == MotionEvent.ACTION_UP) {
      v.performClick();
    }
    if (event.getAction() == MotionEvent.ACTION_DOWN) {
      FragmentUtils.getParentUnsafe(this, SearchFragmentListener.class).onSearchListTouch();
    }
    return false;
  }

  @Override
  public void placeVoiceCall(String phoneNumber, int ranking) {
    placeCall(phoneNumber, ranking, false);
  }

  @Override
  public void placeVideoCall(String phoneNumber, int ranking) {
    placeCall(phoneNumber, ranking, true);
  }

  @Override
  public void sendSms(String phoneNumber) {
    if (!TextUtils.isEmpty(phoneNumber) && getContext() != null) {
      DialerUtils.startActivityWithErrorToast(getContext(), IntentUtil.getSendSmsIntent(phoneNumber));
    }
  }

  @Override
  public void openCallHistory(
      long contactId,
      Uri contactUri,
      String name,
      String number,
      String label,
      long photoId,
      String photoUri) {
    if (getContext() == null) {
      return;
    }
    final android.content.Context appContext = getContext().getApplicationContext();
    DialerExecutorComponent.get(appContext)
        .backgroundExecutor()
        .execute(
            () -> {
              CallDetailsEntries.Builder entries = CallDetailsEntries.newBuilder();
              if (!TextUtils.isEmpty(number) && PermissionsUtil.hasCallLogReadPermissions(appContext)) {
                String[] projection =
                    new String[] {
                      Calls._ID,
                      Calls.NUMBER,
                      Calls.TYPE,
                      Calls.DATE,
                      Calls.DURATION,
                      Calls.FEATURES,
                      Calls.DATA_USAGE
                    };
                try (Cursor c =
                    appContext
                        .getContentResolver()
                        .query(
                            Calls.CONTENT_URI,
                            projection,
                            null,
                            null,
                            Calls.DEFAULT_SORT_ORDER + " LIMIT 500")) {
                  if (c != null) {
                    while (c.moveToNext()) {
                      String callNum = c.getString(1);
                      if (PhoneNumberUtils.compare(callNum, number)) {
                        entries.addEntries(
                            CallDetailsEntry.newBuilder()
                                .setCallId(c.getLong(0))
                                .setCallType(c.getInt(2))
                                .setDate(c.getLong(3))
                                .setDuration(c.getLong(4))
                                .setFeatures(c.getInt(5))
                                .setDataUsage(c.getLong(6))
                                .setCallMappingId(String.valueOf(c.getLong(3)))
                                .build());
                      }
                    }
                  }
                }
              }
              CallDetailsEntries built = entries.build();
              ThreadUtil.postOnUiThread(
                  () -> {
                    if (!isAdded() || getContext() == null) {
                      return;
                    }
                    if (built.getEntriesCount() > 0) {
                      DialerContact.Builder contact =
                          DialerContact.newBuilder()
                              .setPhotoId(photoId)
                              .setContactType(LetterTileDrawable.TYPE_DEFAULT)
                              .setNameOrNumber(TextUtils.isEmpty(name) ? number : name);
                      if (photoUri != null) {
                        contact.setPhotoUri(photoUri);
                      }
                      if (contactUri != null) {
                        contact.setContactUri(contactUri.toString());
                      }
                      if (!TextUtils.isEmpty(number)) {
                        contact.setNumber(number);
                        contact.setDisplayNumber(number);
                      }
                      if (!TextUtils.isEmpty(label)) {
                        contact.setNumberLabel(label);
                      }
                      startActivity(
                          OldCallDetailsActivity.newInstance(
                              getContext(), built, contact.build(), false, false));
                    } else {
                      startActivity(new Intent(getContext(), CallLogActivity.class));
                    }
                  });
            });
  }

  @Override
  public void onScopedContactClicked(
      @SearchScope int scope,
      long contactId,
      Uri contactUri,
      String name,
      String number,
      int ranking) {
    if (getContext() == null) {
      return;
    }
    switch (scope) {
      case SearchScope.CALL:
        if (!TextUtils.isEmpty(number)) {
          placeVoiceCall(number, ranking);
        }
        break;
      case SearchScope.MESSAGE:
        sendSms(number);
        break;
      case SearchScope.EDIT:
        if (contactUri != null) {
          DialerUtils.startActivityWithErrorToast(
              getContext(), new Intent(Intent.ACTION_EDIT, contactUri));
        }
        break;
      case SearchScope.EMAIL:
        openEmailForContact(contactId);
        break;
      case SearchScope.BIRTHDAYS:
        if (!TextUtils.isEmpty(number)) {
          placeVoiceCall(number, ranking);
        } else if (contactUri != null) {
          DialerUtils.startActivityWithErrorToast(
              getContext(), new Intent(Intent.ACTION_VIEW, contactUri));
        }
        break;
      default:
        if (!TextUtils.isEmpty(number)) {
          placeVoiceCall(number, ranking);
        }
        break;
    }
  }

  private void openEmailForContact(long contactId) {
    if (getContext() == null) {
      return;
    }
    final android.content.Context appContext = getContext().getApplicationContext();
    DialerExecutorComponent.get(appContext)
        .backgroundExecutor()
        .execute(
            () -> {
              String emailAddress = null;
              if (PermissionsUtil.hasContactsReadPermissions(appContext)) {
                try (Cursor c =
                    appContext
                        .getContentResolver()
                        .query(
                            Email.CONTENT_URI,
                            new String[] {Email.ADDRESS},
                            Email.CONTACT_ID + "=?",
                            new String[] {Long.toString(contactId)},
                            Email.IS_PRIMARY + " DESC")) {
                  if (c != null && c.moveToFirst()) {
                    emailAddress = c.getString(0);
                  }
                }
              }
              final String resolvedEmail = emailAddress;
              ThreadUtil.postOnUiThread(
                  () -> {
                    if (!isAdded() || getContext() == null) {
                      return;
                    }
                    if (!TextUtils.isEmpty(resolvedEmail)) {
                      DialerUtils.startActivityWithErrorToast(
                          getContext(),
                          new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + resolvedEmail)));
                    } else {
                      Toast.makeText(
                              getContext(), R.string.search_no_email_for_contact, Toast.LENGTH_SHORT)
                          .show();
                    }
                  });
            });
  }

  @Override
  public void onCommandSelected(@SearchScope int scope) {
    SearchFragmentListener parent = FragmentUtils.getParent(this, SearchFragmentListener.class);
    if (parent != null) {
      parent.onSearchCommandSelected(scope);
    }
  }

  private void placeCall(String phoneNumber, int position, boolean isVideoCall) {
    CallSpecificAppData callSpecificAppData =
        CallSpecificAppData.newBuilder()
            .setCallInitiationType(callInitiationType)
            .setAllowAssistedDialing(true)
            .build();
    PreCall.start(
        getContext(),
        new CallIntentBuilder(phoneNumber, callSpecificAppData)
            .setIsVideoCall(isVideoCall)
            .setAllowAssistedDial(true));
    FragmentUtils.getParentUnsafe(this, SearchFragmentListener.class).onCallPlacedFromSearch();
  }

  /** Callback to {@link NewSearchFragment}'s parent to be notified of important events. */
  public interface SearchFragmentListener {

    /** Called when the list view in {@link NewSearchFragment} is clicked. */
    void onSearchListTouch();

    /** Called when a call is placed from the search fragment. */
    void onCallPlacedFromSearch();

    /** Called when a permission is about to be requested. */
    void requestingPermission();

    /** Called when a search command shortcut activates a search scope. */
    default void onSearchCommandSelected(@SearchScope int scope) {}
  }
}
