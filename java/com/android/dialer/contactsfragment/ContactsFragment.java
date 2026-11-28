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
 * limitations under the License.
 */

package com.android.dialer.contactsfragment;

import static android.Manifest.permission.READ_CONTACTS;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract.CommonDataKinds.Event;
import android.provider.ContactsContract.Contacts;
import android.provider.ContactsContract.Data;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.View.OnScrollChangeListener;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.IntDef;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.loader.app.LoaderManager;
import androidx.loader.content.Loader;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.android.dialer.R;
import com.android.dialer.common.Assert;
import com.android.dialer.common.FragmentUtils;
import com.android.dialer.common.LogUtil;
import com.android.dialer.common.concurrent.DialerExecutorComponent;
import com.android.dialer.common.concurrent.ThreadUtil;
import com.android.dialer.contactsfragment.ContactsTopSectionViewHolder.FavoriteContactItem;
import com.android.dialer.contactsfragment.ContactsTopSectionViewHolder.FavoritesCarouselAdapter;
import com.android.dialer.contactsfragment.ContactsTopSectionViewHolder.UpcomingEventItem;
import com.android.dialer.speeddial.loader.SpeedDialUiItem;
import com.android.dialer.speeddial.loader.UiItemLoaderComponent;
import com.android.dialer.storage.StorageComponent;
import com.android.dialer.util.DialerUtils;
import com.android.dialer.util.IntentUtil;
import com.android.dialer.util.PermissionsUtil;
import com.android.dialer.widget.EmptyContentView;
import com.android.dialer.widget.EmptyContentView.OnEmptyViewActionButtonClickedListener;

import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Fragment containing a list of all contacts. */
public class ContactsFragment extends Fragment
    implements LoaderManager.LoaderCallbacks<Cursor>,
        OnScrollChangeListener,
        OnEmptyViewActionButtonClickedListener {

  /** An enum for the different types of headers that be inserted at position 0 in the list. */
  @Retention(RetentionPolicy.SOURCE)
  @IntDef({Header.NONE, Header.ADD_CONTACT})
  public @interface Header {
    int NONE = 0;
    /** Header that allows the user to add a new contact. */
    int ADD_CONTACT = 1;
  }

  private static final String EXTRA_HEADER = "extra_header";
  private static final String EXTRA_HAS_PHONE_NUMBERS = "extra_has_phone_numbers";
  private static final String KEY_HAS_FAVORITES = "contacts_has_favorites";

  /**
   * Listen to broadcast events about permissions in order to be notified if the READ_CONTACTS
   * permission is granted via the UI in another fragment.
   */
  private final BroadcastReceiver readContactsPermissionGrantedReceiver =
      new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
          loadContacts();
        }
      };

  private final ActivityResultLauncher<String[]> permissionLauncher = registerForActivityResult(
          new ActivityResultContracts.RequestMultiplePermissions(),
          grantResults -> {
            if (grantResults.size() >= 1  && grantResults.values().iterator().next()) {
              String key = grantResults.keySet().iterator().next();
              // Force a refresh of the data since we were missing the permission before this.
              PermissionsUtil.notifyPermissionGranted(getContext(), key);
            }
          });

  private FastScroller fastScroller;
  private TextView anchoredHeader;
  private View contactsAppBar;
  private RecyclerView favoritesRecycler;
  private FavoritesCarouselAdapter favoritesAdapter;
  private RecyclerView recyclerView;
  private LinearLayoutManager manager;
  private ContactsAdapter adapter;
  private EmptyContentView emptyContentView;
  private View addContactFab;

  private @Header int header;

  private boolean hasPhoneNumbers;
  private boolean skipNextResumeReload;
  private String query;

  /**
   * Used to get a configured instance of ContactsFragment.
   *
   * <p>Current example of this fragment are the contacts tab and in creating a new favorite
   * contact. For example, the contacts tab we use:
   *
   * <ul>
   *   <li>{@link Header#ADD_CONTACT} to insert a header that allows users to add a contact
   *   <li>Open contact cards on click
   * </ul>
   *
   * And for the add favorite contact screen we might use:
   *
   * <ul>
   *   <li>{@link Header#NONE} so that all rows are contacts (i.e. no header inserted)
   *   <li>Send a selected contact to the parent activity.
   * </ul>
   *
   * @param header determines the type of header inserted at position 0 in the contacts list
   */
  public static ContactsFragment newInstance(@Header int header) {
    ContactsFragment fragment = new ContactsFragment();
    Bundle args = new Bundle();
    args.putInt(EXTRA_HEADER, header);
    fragment.setArguments(args);
    return fragment;
  }

  @SuppressWarnings("WrongConstant")
  @Override
  public void onCreate(@Nullable Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    header = getArguments().getInt(EXTRA_HEADER);
    hasPhoneNumbers = getArguments().getBoolean(EXTRA_HAS_PHONE_NUMBERS);
    if (savedInstanceState == null) {
      // The onHiddenChanged callback does not get called the first time the fragment is
      // attached, so call it ourselves here.
      onHiddenChanged(false);
    }
  }

  @Override
  public void onStart() {
    super.onStart();
    PermissionsUtil.registerPermissionReceiver(
        getActivity(), readContactsPermissionGrantedReceiver, READ_CONTACTS);
  }

  @Override
  public void onStop() {
    PermissionsUtil.unregisterPermissionReceiver(
        getActivity(), readContactsPermissionGrantedReceiver);
    super.onStop();
  }

  @Nullable
  @Override
  public View onCreateView(
      LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
    View view = inflater.inflate(R.layout.fragment_contacts, container, false);
    fastScroller = view.findViewById(R.id.fast_scroller);
    anchoredHeader = view.findViewById(R.id.header);
    OnContactSelectedListener contactSelectedListener =
        FragmentUtils.getParent(this, OnContactSelectedListener.class);
    contactsAppBar = view.findViewById(R.id.contacts_app_bar);
    favoritesRecycler = view.findViewById(R.id.contacts_favorites_recycler);
    if (favoritesRecycler != null && header != Header.NONE) {
      favoritesAdapter = new FavoritesCarouselAdapter(getContext(), contactSelectedListener);
      favoritesRecycler.setLayoutManager(
          new LinearLayoutManager(getContext(), LinearLayoutManager.HORIZONTAL, false));
      favoritesRecycler.setAdapter(favoritesAdapter);
      if (PermissionsUtil.hasContactsReadPermissions(getContext())) {
        Context appContext = getContext().getApplicationContext();
        ImmutableList<SpeedDialUiItem> cached =
            UiItemLoaderComponent.get(appContext).speedDialUiItemMutator().getCachedUiItems();
        if (cached != null) {
          applyFavorites(toOrderedFavoriteItems(cached), appContext);
        } else if (contactsAppBar != null
            && StorageComponent.get(appContext)
                .unencryptedSharedPrefs()
                .getBoolean(KEY_HAS_FAVORITES, false)) {
          contactsAppBar.setMinimumHeight(
              Math.round(118 * getResources().getDisplayMetrics().density));
          favoritesRecycler.setVisibility(View.INVISIBLE);
        }
      }
    }
    recyclerView = view.findViewById(R.id.recycler_view);
    adapter = new ContactsAdapter(getContext(), header, contactSelectedListener);
    recyclerView.setAdapter(adapter);
    manager =
        new LinearLayoutManager(getContext()) {
          @Override
          public void onLayoutChildren(RecyclerView.Recycler recycler, RecyclerView.State state) {
            super.onLayoutChildren(recycler, state);
            int itemsShown = findLastVisibleItemPosition() - findFirstVisibleItemPosition() + 1;
            if (adapter.getItemCount() > itemsShown) {
              fastScroller.setVisibility(View.VISIBLE);
              recyclerView.setOnScrollChangeListener(ContactsFragment.this);
            } else {
              fastScroller.setVisibility(View.GONE);
            }
          }
        };
    recyclerView.setLayoutManager(manager);

    emptyContentView = view.findViewById(R.id.empty_list_view);
    emptyContentView.setImage(R.drawable.empty_contacts);
    emptyContentView.setActionClickedListener(this);

    addContactFab = view.findViewById(R.id.contacts_add_fab);
    if (addContactFab != null) {
      addContactFab.setVisibility(header == Header.NONE ? View.GONE : View.VISIBLE);
      addContactFab.setOnClickListener(
          v ->
              DialerUtils.startActivityWithErrorToast(
                  getContext(),
                  IntentUtil.getNewContactIntent(),
                  R.string.add_contact_not_available));
    }

    if (PermissionsUtil.hasContactsReadPermissions(getContext())) {
      loadContacts();
    } else {
      emptyContentView.setDescription(R.string.permission_no_contacts);
      emptyContentView.setActionLabel(R.string.permission_single_turn_on);
      emptyContentView.setVisibility(View.VISIBLE);
      recyclerView.setVisibility(View.GONE);
      if (favoritesRecycler != null) {
        favoritesRecycler.setVisibility(View.GONE);
      }
      if (addContactFab != null) {
        addContactFab.setVisibility(View.GONE);
      }
    }

    return view;
  }

  @Override
  public void onResume() {
    super.onResume();
    if (skipNextResumeReload) {
      skipNextResumeReload = false;
      return;
    }
    if (getActivity() != null
        && isAdded()
        && PermissionsUtil.hasContactsReadPermissions(getContext())) {
      LoaderManager.getInstance(this).restartLoader(0, null, this);
      loadTopSectionData();
    }
  }

  /** @return a loader according to sort order and display order. */
  @Override
  public Loader<Cursor> onCreateLoader(int id, Bundle args) {
    ContactsCursorLoader cursorLoader = new ContactsCursorLoader(getContext(), hasPhoneNumbers);
    cursorLoader.setQuery(query);
    return cursorLoader;
  }

  @Override
  public void onLoadFinished(Loader<Cursor> loader, Cursor cursor) {
    LogUtil.enterBlock("ContactsFragment.onLoadFinished");
    if (cursor == null || cursor.getCount() == 0) {
      emptyContentView.setDescription(R.string.all_contacts_empty);
      emptyContentView.setActionLabel(R.string.all_contacts_empty_add_contact_action);
      emptyContentView.setVisibility(View.VISIBLE);
      recyclerView.setVisibility(View.GONE);
    } else {
      emptyContentView.setVisibility(View.GONE);
      recyclerView.setVisibility(View.VISIBLE);
      if (addContactFab != null && header != Header.NONE) {
        addContactFab.setVisibility(View.VISIBLE);
      }
      adapter.updateCursor(cursor);

      fastScroller.setup(adapter, manager);
    }
  }

  @Override
  public void onLoaderReset(Loader<Cursor> loader) {
    recyclerView.setAdapter(null);
    recyclerView.setOnScrollChangeListener(null);
    adapter = null;
  }

  /*
   * When our recycler view updates, we need to ensure that our row headers and anchored header
   * are in the correct state.
   *
   * The general rule is, when the row headers are shown, our anchored header is hidden. When the
   * recycler view is scrolling through a sublist that has more than one element, we want to show
   * out anchored header, to create the illusion that our row header has been anchored. In all
   * other situations, we want to hide the anchor because that means we are transitioning between
   * two sublists.
   */
  @Override
  public void onScrollChange(View v, int scrollX, int scrollY, int oldScrollX, int oldScrollY) {
    fastScroller.updateContainerAndScrollBarPosition(recyclerView);

    OnContactsListScrolledListener listener =
        FragmentUtils.getParent(this, OnContactsListScrolledListener.class);
    if (listener != null) {
      listener.onContactsListScrolled(
          recyclerView.getScrollState() == RecyclerView.SCROLL_STATE_DRAGGING
              || fastScroller.isDragStarted());
    }
  }

  @Override
  public void onEmptyViewActionButtonClicked() {
    if (emptyContentView.getActionLabel() == R.string.permission_single_turn_on) {
      String[] deniedPermissions =
          PermissionsUtil.getPermissionsCurrentlyDenied(
              getContext(), PermissionsUtil.allContactsGroupPermissionsUsedInDialer);
      if (deniedPermissions.length > 0) {
        LogUtil.i(
            "ContactsFragment.onEmptyViewActionButtonClicked",
            "Requesting permissions: " + Arrays.toString(deniedPermissions));
        permissionLauncher.launch(deniedPermissions);
      }

    } else if (emptyContentView.getActionLabel()
        == R.string.all_contacts_empty_add_contact_action) {
      // Add new contact
      DialerUtils.startActivityWithErrorToast(
          getContext(), IntentUtil.getNewContactIntent(), R.string.add_contact_not_available);
    } else {
      throw Assert.createIllegalStateFailException("Invalid empty content view action label.");
    }
  }

  @Override
  public void onHiddenChanged(boolean hidden) {
    super.onHiddenChanged(hidden);
    OnContactsFragmentHiddenChangedListener listener =
        FragmentUtils.getParent(this, OnContactsFragmentHiddenChangedListener.class);
    if (listener != null) {
      listener.onContactsFragmentHiddenChanged(hidden);
    }
    if (!hidden && isAdded() && adapter != null && getContext() != null) {
      loadTopSectionData();
    }
  }

  private void loadContacts() {
    skipNextResumeReload = true;
    LoaderManager.getInstance(this).initLoader(0, null, this);
    recyclerView.setVisibility(View.VISIBLE);
    emptyContentView.setVisibility(View.GONE);
    if (addContactFab != null && header != Header.NONE) {
      addContactFab.setVisibility(View.VISIBLE);
    }
    loadTopSectionData();
  }

  private void loadTopSectionData() {
    if (header == Header.NONE
        || getContext() == null
        || !PermissionsUtil.hasContactsReadPermissions(getContext())) {
      return;
    }
    final Context appContext = getContext().getApplicationContext();
    Futures.addCallback(
        UiItemLoaderComponent.get(appContext).speedDialUiItemMutator().loadSpeedDialUiItems(),
        new FutureCallback<ImmutableList<SpeedDialUiItem>>() {
          @Override
          public void onSuccess(ImmutableList<SpeedDialUiItem> speedDialUiItems) {
            if (!isAdded() || favoritesRecycler == null || favoritesAdapter == null) {
              return;
            }
            applyFavorites(toOrderedFavoriteItems(speedDialUiItems), appContext);
          }

          @Override
          public void onFailure(Throwable t) {
            LogUtil.e("ContactsFragment.loadTopSectionData", "Failed to load favorites", t);
          }
        },
        DialerExecutorComponent.get(appContext).uiExecutor());

    DialerExecutorComponent.get(appContext)
        .backgroundExecutor()
        .execute(
            () -> {
              List<UpcomingEventItem> events = queryUpcomingEvents(appContext);
              ThreadUtil.postOnUiThread(
                  () -> {
                    if (isAdded() && adapter != null) {
                      adapter.setUpcomingEvents(events);
                    }
                  });
            });
  }

  private void applyFavorites(List<FavoriteContactItem> favorites, Context appContext) {
    if (contactsAppBar != null) {
      contactsAppBar.setMinimumHeight(0);
    }
    boolean hasFavorites = !favorites.isEmpty();
    StorageComponent.get(appContext)
        .unencryptedSharedPrefs()
        .edit()
        .putBoolean(KEY_HAS_FAVORITES, hasFavorites)
        .apply();
    if (!hasFavorites) {
      favoritesRecycler.setVisibility(View.GONE);
    } else {
      favoritesRecycler.setVisibility(View.VISIBLE);
      favoritesAdapter.setItems(favorites);
    }
  }

  private static List<FavoriteContactItem> toOrderedFavoriteItems(
      ImmutableList<SpeedDialUiItem> speedDialUiItems) {
    List<SpeedDialUiItem> starredItems = new ArrayList<>();
    for (SpeedDialUiItem item : speedDialUiItems) {
      if (item.isStarred()) {
        starredItems.add(item);
      }
    }
    // Match SpeedDialAdapter's exact pinned position ordering used in Calls view.
    starredItems.sort(
        (o1, o2) ->
            Integer.compare(o1.pinnedPosition().orElse(-1), o2.pinnedPosition().orElse(-1)));

    List<FavoriteContactItem> result = new ArrayList<>(starredItems.size());
    Set<Long> seenContactIds = new HashSet<>();
    for (SpeedDialUiItem item : starredItems) {
      if (!seenContactIds.add(item.contactId())) {
        continue;
      }
      Uri contactUri = Contacts.getLookupUri(item.contactId(), item.lookupKey());
      Uri photoUri = TextUtils.isEmpty(item.photoUri()) ? null : Uri.parse(item.photoUri());
      result.add(
          new FavoriteContactItem(
              item.contactId(), contactUri, item.name(), item.photoId(), photoUri));
    }
    return result;
  }

  private static List<UpcomingEventItem> queryUpcomingEvents(Context context) {
    final class EventCandidate {
      final long daysUntil;
      final UpcomingEventItem item;

      EventCandidate(long daysUntil, UpcomingEventItem item) {
        this.daysUntil = daysUntil;
        this.item = item;
      }
    }

    List<EventCandidate> candidates = new ArrayList<>();
    LocalDate today = LocalDate.now();
    String[] projection =
        new String[] {
          Event.CONTACT_ID,
          Data.DISPLAY_NAME_PRIMARY,
          Data.LOOKUP_KEY,
          Event.TYPE,
          Event.START_DATE
        };
    String selection =
        Data.MIMETYPE + "=? AND (" + Event.TYPE + "=? OR " + Event.TYPE + "=?)";
    String[] selectionArgs =
        new String[] {
          Event.CONTENT_ITEM_TYPE,
          Integer.toString(Event.TYPE_ANNIVERSARY),
          Integer.toString(Event.TYPE_BIRTHDAY)
        };

    Set<String> seenKeys = new HashSet<>();
    try (Cursor c =
        context
            .getContentResolver()
            .query(Data.CONTENT_URI, projection, selection, selectionArgs, null)) {
      if (c != null) {
        while (c.moveToNext()) {
          long contactId = c.getLong(0);
          String name = c.getString(1);
          String lookupKey = c.getString(2);
          int eventType = c.getInt(3);
          String startDate = c.getString(4);
          if (TextUtils.isEmpty(name) || TextUtils.isEmpty(startDate)) {
            continue;
          }
          long daysUntil = computeDaysUntil(today, startDate);
          if (daysUntil < 0 || daysUntil > 30) {
            continue;
          }
          String dedupeKey = contactId + "|" + eventType;
          if (!seenKeys.add(dedupeKey)) {
            continue;
          }
          String label = formatEventLabel(context, name, eventType, daysUntil);
          Uri contactUri = Contacts.getLookupUri(contactId, lookupKey);
          candidates.add(new EventCandidate(daysUntil, new UpcomingEventItem(contactId, contactUri, label)));
        }
      }
    }

    candidates.sort(Comparator.comparingLong(e -> e.daysUntil));
    List<UpcomingEventItem> top = new ArrayList<>();
    for (int i = 0; i < Math.min(2, candidates.size()); i++) {
      top.add(candidates.get(i).item);
    }
    return top;
  }

  private static long computeDaysUntil(LocalDate today, String startDate) {
    String normalized = startDate.startsWith("--") ? startDate.substring(2) : startDate;
    String[] parts = normalized.split("-");
    try {
      int month;
      int day;
      if (startDate.startsWith("--") && parts.length >= 2) {
        month = Integer.parseInt(parts[0]);
        day = Integer.parseInt(parts[1]);
      } else if (parts.length >= 3) {
        month = Integer.parseInt(parts[1]);
        day = Integer.parseInt(parts[2]);
      } else {
        return -1;
      }
      LocalDate target = LocalDate.of(today.getYear(), month, day);
      if (target.isBefore(today)) {
        target = target.plusYears(1);
      }
      return ChronoUnit.DAYS.between(today, target);
    } catch (NumberFormatException | DateTimeException e) {
      return -1;
    }
  }

  private static String formatEventLabel(
      Context context, String name, int eventType, long daysUntil) {
    if (eventType == Event.TYPE_ANNIVERSARY) {
      if (daysUntil == 0) {
        return context.getString(R.string.contacts_event_anniversary_today, name);
      } else if (daysUntil == 1) {
        return context.getString(R.string.contacts_event_anniversary_tomorrow, name);
      }
      return context.getString(R.string.contacts_event_anniversary_in_days, name, daysUntil);
    }
    if (daysUntil == 0) {
      return context.getString(R.string.contacts_event_birthday_today, name);
    } else if (daysUntil == 1) {
      return context.getString(R.string.contacts_event_birthday_tomorrow, name);
    }
    return context.getString(R.string.contacts_event_birthday_in_days, name, daysUntil);
  }

  /** Listener for contacts list scroll state. */
  public interface OnContactsListScrolledListener {
    void onContactsListScrolled(boolean isDragging);
  }

  /** Listener to notify parents when a contact is selected. */
  public interface OnContactSelectedListener {

    /** Called when a contact is selected in {@link ContactsFragment}. */
    void onContactSelected(ImageView photo, Uri contactUri, long contactId);
  }

  /** Listener for contacts fragment hidden state */
  public interface OnContactsFragmentHiddenChangedListener {
    void onContactsFragmentHiddenChanged(boolean hidden);
  }
}
