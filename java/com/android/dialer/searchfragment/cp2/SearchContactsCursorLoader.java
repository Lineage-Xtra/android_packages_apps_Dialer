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

package com.android.dialer.searchfragment.cp2;

import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.database.MergeCursor;
import android.net.Uri;
import android.provider.ContactsContract.CommonDataKinds.Event;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.ContactsContract.Data;
import android.provider.ContactsContract.Directory;
import android.text.TextUtils;
import android.util.ArrayMap;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.loader.content.CursorLoader;

import com.android.dialer.R;
import com.android.dialer.common.LogUtil;
import com.android.dialer.contacts.ContactsComponent;
import com.android.dialer.contacts.displaypreference.ContactDisplayPreferences.DisplayOrder;
import com.android.dialer.contacts.displaypreference.ContactDisplayPreferences.SortOrder;
import com.android.dialer.searchfragment.common.Projections;
import com.android.dialer.searchfragment.common.SearchCursor;
import com.android.dialer.smartdial.SmartDialCursorLoader;
import com.android.dialer.util.PermissionsUtil;

import java.util.Calendar;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Cursor Loader for CP2 contacts. */
public final class SearchContactsCursorLoader extends CursorLoader {

  private final String query;
  private final boolean isRegularSearch;
  private final boolean birthdaysOnly;

  /** @param query Contacts cursor will be filtered based on this query. */
  public SearchContactsCursorLoader(
      Context context, @Nullable String query, boolean isRegularSearch) {
    this(context, query, isRegularSearch, false, false);
  }

  public SearchContactsCursorLoader(
      Context context, @Nullable String query, boolean isRegularSearch, boolean birthdaysOnly) {
    this(context, query, isRegularSearch, birthdaysOnly, false);
  }

  public SearchContactsCursorLoader(
      Context context,
      @Nullable String query,
      boolean isRegularSearch,
      boolean birthdaysOnly,
      boolean showAllWhenEmpty) {
    super(
        context,
        buildUri(query, showAllWhenEmpty),
        getProjection(context),
        getWhere(context),
        null,
        getSortKey(context) + " ASC");
    this.query = TextUtils.isEmpty(query) ? "" : query;
    this.isRegularSearch = isRegularSearch;
    this.birthdaysOnly = birthdaysOnly;
  }

  private static String[] getProjection(Context context) {
    boolean displayOrderPrimary =
        (ContactsComponent.get(context).contactDisplayPreferences().getDisplayOrder()
            == DisplayOrder.PRIMARY);
    return displayOrderPrimary
        ? Projections.CP2_PROJECTION
        : Projections.CP2_PROJECTION_ALTERNATIVE;
  }

  private static String getWhere(Context context) {
    String where = getProjection(context)[Projections.DISPLAY_NAME] + " IS NOT NULL";
    where += " AND " + Phone.NUMBER + " IS NOT NULL";
    return where;
  }

  private static String getSortKey(Context context) {
    boolean sortOrderPrimary =
        (ContactsComponent.get(context).contactDisplayPreferences().getSortOrder()
            == SortOrder.BY_PRIMARY);
    return sortOrderPrimary ? Phone.SORT_KEY_PRIMARY : Phone.SORT_KEY_ALTERNATIVE;
  }

  private static Uri buildUri(String query, boolean showAllWhenEmpty) {
    if (showAllWhenEmpty && TextUtils.isEmpty(query)) {
      return Phone.CONTENT_URI;
    }
    return Phone.CONTENT_FILTER_URI.buildUpon().appendPath(query).build();
  }

  @Override
  public Cursor loadInBackground() {
    if (!PermissionsUtil.hasContactsReadPermissions(getContext())) {
      LogUtil.i("SearchContactsCursorLoader.loadInBackground", "Contacts permission denied.");
      return null;
    }
    if (birthdaysOnly) {
      return birthdaysThisMonthLoadInBackground();
    }
    return isRegularSearch ? regularSearchLoadInBackground() : dialpadSearchLoadInBackground();
  }

  private Cursor birthdaysThisMonthLoadInBackground() {
    int currentMonth = Calendar.getInstance().get(Calendar.MONTH) + 1;
    String lowerQuery = query.toLowerCase(Locale.getDefault()).trim();
    MatrixCursor resultCursor = new MatrixCursor(Projections.CP2_PROJECTION);

    String[] eventProjection =
        new String[] {
          Event.CONTACT_ID,
          Data.DISPLAY_NAME_PRIMARY,
          Data.PHOTO_ID,
          Data.PHOTO_THUMBNAIL_URI,
          Data.LOOKUP_KEY,
          Event.START_DATE
        };
    String selection = Data.MIMETYPE + "=? AND " + Event.TYPE + "=?";
    String[] selectionArgs =
        new String[] {Event.CONTENT_ITEM_TYPE, Integer.toString(Event.TYPE_BIRTHDAY)};

    Map<Long, String> phoneByContact = loadPrimaryPhonesByContact();
    Set<Long> addedContactIds = new HashSet<>();

    try (Cursor c =
        getContext()
            .getContentResolver()
            .query(
                Data.CONTENT_URI,
                eventProjection,
                selection,
                selectionArgs,
                Data.DISPLAY_NAME_PRIMARY + " ASC")) {
      if (c != null) {
        while (c.moveToNext()) {
          long contactId = c.getLong(0);
          String name = c.getString(1);
          String startDate = c.getString(5);
          if (TextUtils.isEmpty(name) || !isDateInMonth(startDate, currentMonth)) {
            continue;
          }
          if (!TextUtils.isEmpty(lowerQuery)
              && !name.toLowerCase(Locale.getDefault()).contains(lowerQuery)) {
            continue;
          }
          if (!addedContactIds.add(contactId)) {
            continue;
          }
          Object[] row = new Object[Projections.CP2_PROJECTION.length];
          row[Projections.ID] = contactId;
          row[Projections.PHONE_TYPE] = Phone.TYPE_CUSTOM;
          row[Projections.PHONE_LABEL] = startDate;
          row[Projections.PHONE_NUMBER] = phoneByContact.getOrDefault(contactId, "");
          row[Projections.DISPLAY_NAME] = name;
          row[Projections.PHOTO_ID] = c.getLong(2);
          row[Projections.PHOTO_URI] = c.getString(3);
          row[Projections.LOOKUP_KEY] = c.getString(4);
          row[Projections.CARRIER_PRESENCE] = 0;
          row[Projections.CONTACT_ID] = contactId;
          resultCursor.addRow(row);
        }
      }
    }

    if (resultCursor.getCount() == 0) {
      return new RegularSearchCursor(new Cursor[] {resultCursor});
    }
    MatrixCursor headerCursor = new MatrixCursor(SearchCursor.HEADER_PROJECTION);
    headerCursor.addRow(new String[] {getContext().getString(R.string.search_birthdays_header)});
    return new RegularSearchCursor(new Cursor[] {headerCursor, resultCursor});
  }

  private Map<Long, String> loadPrimaryPhonesByContact() {
    Map<Long, String> phones = new ArrayMap<>();
    String[] projection = new String[] {Phone.CONTACT_ID, Phone.NUMBER};
    try (Cursor c =
        getContext()
            .getContentResolver()
            .query(
                Phone.CONTENT_URI,
                projection,
                Phone.NUMBER + " IS NOT NULL",
                null,
                Phone.IS_PRIMARY + " DESC")) {
      if (c != null) {
        while (c.moveToNext()) {
          long contactId = c.getLong(0);
          String number = c.getString(1);
          if (!phones.containsKey(contactId) && !TextUtils.isEmpty(number)) {
            phones.put(contactId, number);
          }
        }
      }
    }
    return phones;
  }

  private static boolean isDateInMonth(@Nullable String startDate, int targetMonth) {
    if (TextUtils.isEmpty(startDate)) {
      return false;
    }
    // Supports standard ContactsContract formats: YYYY-MM-DD and --MM-DD
    String normalized = startDate.startsWith("--") ? startDate.substring(2) : startDate;
    String[] parts = normalized.split("-");
    try {
      int month;
      if (startDate.startsWith("--") && parts.length >= 1) {
        month = Integer.parseInt(parts[0]);
      } else if (parts.length >= 2) {
        month = Integer.parseInt(parts[1]);
      } else {
        return false;
      }
      return month == targetMonth;
    } catch (NumberFormatException e) {
      return false;
    }
  }

  private Cursor regularSearchLoadInBackground() {
    return RegularSearchCursor.newInstance(getContext(), super.loadInBackground());
  }

  private Cursor dialpadSearchLoadInBackground() {
    SmartDialCursorLoader loader = new SmartDialCursorLoader(getContext());
    loader.configureQuery(query);
    Cursor cursor = loader.loadInBackground();
    return SmartDialCursor.newInstance(getContext(), cursor);
  }

  static class SmartDialCursor extends MergeCursor implements SearchCursor {

    static SmartDialCursor newInstance(Context context, Cursor smartDialCursor) {
      if (smartDialCursor == null || smartDialCursor.getCount() == 0) {
        LogUtil.i("SmartDialCursor.newInstance", "Cursor was null or empty");
        return new SmartDialCursor(new Cursor[] {new MatrixCursor(Projections.CP2_PROJECTION)});
      }

      MatrixCursor headerCursor = new MatrixCursor(HEADER_PROJECTION);
      headerCursor.addRow(new String[] {context.getString(R.string.all_contacts)});
      return new SmartDialCursor(
          new Cursor[] {headerCursor, convertSmartDialCursorToSearchCursor(smartDialCursor)});
    }

    private SmartDialCursor(Cursor[] cursors) {
      super(cursors);
    }

    @Override
    public boolean isHeader() {
      return isFirst();
    }

    @Override
    public boolean updateQuery(@Nullable String query) {
      return false;
    }

    @Override
    public long getDirectoryId() {
      return Directory.DEFAULT;
    }

    private static MatrixCursor convertSmartDialCursorToSearchCursor(Cursor smartDialCursor) {
      MatrixCursor cursor = new MatrixCursor(Projections.CP2_PROJECTION);
      if (!smartDialCursor.moveToFirst()) {
        return cursor;
      }

      do {
        Object[] newRow = new Object[Projections.CP2_PROJECTION.length];
        for (int i = 0; i < Projections.CP2_PROJECTION.length; i++) {
          String column = Projections.CP2_PROJECTION[i];
          int index = smartDialCursor.getColumnIndex(column);
          if (index != -1) {
            switch (smartDialCursor.getType(index)) {
              case FIELD_TYPE_INTEGER:
                newRow[i] = smartDialCursor.getInt(index);
                break;
              case FIELD_TYPE_STRING:
                newRow[i] = smartDialCursor.getString(index);
                break;
              case FIELD_TYPE_FLOAT:
                newRow[i] = smartDialCursor.getFloat(index);
                break;
              case FIELD_TYPE_BLOB:
                newRow[i] = smartDialCursor.getBlob(index);
                break;
              case FIELD_TYPE_NULL:
              default:
                // No-op
                break;
            }
          }
        }
        cursor.addRow(newRow);
      } while (smartDialCursor.moveToNext());
      return cursor;
    }
  }

  static class RegularSearchCursor extends MergeCursor implements SearchCursor {

    static RegularSearchCursor newInstance(Context context, Cursor regularSearchCursor) {
      if (regularSearchCursor == null || regularSearchCursor.getCount() == 0) {
        LogUtil.i("RegularSearchCursor.newInstance", "Cursor was null or empty");
        return new RegularSearchCursor(new Cursor[] {new MatrixCursor(Projections.CP2_PROJECTION)});
      }

      MatrixCursor headerCursor = new MatrixCursor(HEADER_PROJECTION);
      headerCursor.addRow(new String[] {context.getString(R.string.all_contacts)});
      return new RegularSearchCursor(new Cursor[] {headerCursor, regularSearchCursor});
    }

    public RegularSearchCursor(Cursor[] cursors) {
      super(cursors);
    }

    @Override
    public boolean isHeader() {
      return isFirst();
    }

    @Override
    public boolean updateQuery(@NonNull String query) {
      return false; // no-op
    }

    @Override
    public long getDirectoryId() {
      return 0; // no-op
    }
  }
}
