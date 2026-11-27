/*
 * Copyright (C) 2017 The Android Open Source Project
 * Copyright (C) 2023-2025 The LineageOS Project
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

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract.Contacts;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.IntDef;
import androidx.collection.ArrayMap;
import androidx.recyclerview.widget.RecyclerView;

import com.android.dialer.R;
import com.android.dialer.common.Assert;
import com.android.dialer.common.LogUtil;
import com.android.dialer.contactphoto.ContactPhotoManager;
import com.android.dialer.contactsfragment.ContactsFragment.Header;
import com.android.dialer.contactsfragment.ContactsFragment.OnContactSelectedListener;
import com.android.dialer.contactsfragment.ContactsTopSectionViewHolder.FavoriteContactItem;
import com.android.dialer.contactsfragment.ContactsTopSectionViewHolder.UpcomingEventItem;
import com.android.dialer.lettertile.LetterTileDrawable;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.Collections;
import java.util.List;

/** List adapter for the union of all contacts associated with every account on the device. */
final class ContactsAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

  private static final int UNKNOWN_VIEW_TYPE = 0;
  private static final int TOP_SECTION_VIEW_TYPE = 1;
  private static final int CONTACT_VIEW_TYPE = 2;

  /** An Enum for the different row view types shown by this adapter. */
  @Retention(RetentionPolicy.SOURCE)
  @IntDef({UNKNOWN_VIEW_TYPE, TOP_SECTION_VIEW_TYPE, CONTACT_VIEW_TYPE})
  @interface ContactsViewType {}

  private final ArrayMap<ContactViewHolder, Integer> holderMap = new ArrayMap<>();
  private final Context context;
  private final @Header int header;
  private final OnContactSelectedListener onContactSelectedListener;

  // List of contact sublist headers
  private String[] headers = new String[0];
  // Number of contacts that correspond to each header in {@code headers}.
  private int[] counts = new int[0];
  // Cursor with list of contacts
  private Cursor cursor;

  private List<FavoriteContactItem> favorites = Collections.emptyList();
  private List<UpcomingEventItem> upcomingEvents = Collections.emptyList();

  ContactsAdapter(
      Context context, @Header int header, OnContactSelectedListener onContactSelectedListener) {
    this.context = context;
    this.header = header;
    this.onContactSelectedListener = Assert.isNotNull(onContactSelectedListener);
  }

  void setTopSectionData(
      List<FavoriteContactItem> favorites, List<UpcomingEventItem> upcomingEvents) {
    this.favorites = favorites != null ? favorites : Collections.emptyList();
    this.upcomingEvents = upcomingEvents != null ? upcomingEvents : Collections.emptyList();
    notifyDataSetChanged();
  }

  void updateCursor(Cursor cursor) {
    this.cursor = cursor;
    headers = cursor.getExtras().getStringArray(Contacts.EXTRA_ADDRESS_BOOK_INDEX_TITLES);
    counts = cursor.getExtras().getIntArray(Contacts.EXTRA_ADDRESS_BOOK_INDEX_COUNTS);
    if (headers == null) {
      headers = new String[0];
    }
    if (counts == null) {
      counts = new int[0];
    }
    int sum = 0;
    for (int count : counts) {
      sum += count;
    }

    if (sum != cursor.getCount()) {
      LogUtil.e("ContactsAdapter", "Count sum (%d) != cursor count (%d).", sum, cursor.getCount());
    }
    notifyDataSetChanged();
  }

  private boolean hasTopSection() {
    return header != Header.NONE && (!favorites.isEmpty() || !upcomingEvents.isEmpty());
  }

  @Override
  public RecyclerView.ViewHolder onCreateViewHolder(
      ViewGroup parent, @ContactsViewType int viewType) {
    switch (viewType) {
      case TOP_SECTION_VIEW_TYPE:
        return new ContactsTopSectionViewHolder(
            LayoutInflater.from(context).inflate(R.layout.contacts_top_section, parent, false),
            onContactSelectedListener);
      case CONTACT_VIEW_TYPE:
        return new ContactViewHolder(
            LayoutInflater.from(context).inflate(R.layout.contact_row, parent, false),
            onContactSelectedListener);
      case UNKNOWN_VIEW_TYPE:
      default:
        throw Assert.createIllegalStateFailException("Invalid view type: " + viewType);
    }
  }

  @Override
  public void onBindViewHolder(RecyclerView.ViewHolder viewHolder, int position) {
    if (viewHolder instanceof ContactsTopSectionViewHolder) {
      ((ContactsTopSectionViewHolder) viewHolder).bind(favorites, upcomingEvents);
      return;
    }

    ContactViewHolder contactViewHolder = (ContactViewHolder) viewHolder;
    holderMap.put(contactViewHolder, position);
    int cursorPos = hasTopSection() ? position - 1 : position;
    cursor.moveToPosition(cursorPos);

    String name = getDisplayName(cursor);
    String sectionHeader = getHeaderString(position);
    Uri contactUri = getContactUri(cursor);

    ContactPhotoManager.getInstance(context)
        .loadDialerThumbnailOrPhoto(
            contactViewHolder.getPhoto(),
            contactUri,
            getPhotoId(cursor),
            getPhotoUri(cursor),
            name,
            LetterTileDrawable.TYPE_DEFAULT);

    String photoDescription = context.getString(R.string.description_quick_contact_for, name);
    contactViewHolder.getPhoto().setContentDescription(photoDescription);

    int firstContactPos = hasTopSection() ? 1 : 0;
    boolean isFirstInSection =
        position == firstContactPos || !sectionHeader.equals(getHeaderString(position - 1));
    boolean isLastInSection =
        position == getItemCount() - 1 || !sectionHeader.equals(getHeaderString(position + 1));

    contactViewHolder.bind(
        sectionHeader,
        name,
        contactUri,
        getContactId(cursor),
        isFirstInSection,
        isFirstInSection,
        isLastInSection);
  }

  @Override
  public @ContactsViewType int getItemViewType(int position) {
    if (hasTopSection() && position == 0) {
      return TOP_SECTION_VIEW_TYPE;
    }
    return CONTACT_VIEW_TYPE;
  }

  @Override
  public void onViewRecycled(RecyclerView.ViewHolder contactViewHolder) {
    super.onViewRecycled(contactViewHolder);
    if (contactViewHolder instanceof ContactViewHolder) {
      holderMap.remove(contactViewHolder);
    }
  }

  void refreshHeaders() {
    int firstContactPos = hasTopSection() ? 1 : 0;
    for (ContactViewHolder holder : holderMap.keySet()) {
      int position = holderMap.get(holder);
      boolean showHeader =
          position == firstContactPos
              || !getHeaderString(position).equals(getHeaderString(position - 1));
      holder.getHeaderView().setVisibility(showHeader ? View.VISIBLE : View.GONE);
    }
  }

  @Override
  public int getItemCount() {
    int count = cursor == null || cursor.isClosed() ? 0 : cursor.getCount();
    if (hasTopSection()) {
      count++;
    }
    return count;
  }

  private static String getDisplayName(Cursor cursor) {
    return cursor.getString(ContactsCursorLoader.CONTACT_DISPLAY_NAME);
  }

  private static long getPhotoId(Cursor cursor) {
    return cursor.getLong(ContactsCursorLoader.CONTACT_PHOTO_ID);
  }

  private static Uri getPhotoUri(Cursor cursor) {
    String photoUri = cursor.getString(ContactsCursorLoader.CONTACT_PHOTO_URI);
    return photoUri == null ? null : Uri.parse(photoUri);
  }

  private static Uri getContactUri(Cursor cursor) {
    long contactId = getContactId(cursor);
    String lookupKey = cursor.getString(ContactsCursorLoader.CONTACT_LOOKUP_KEY);
    return Contacts.getLookupUri(contactId, lookupKey);
  }

  private static long getContactId(Cursor cursor) {
    return cursor.getLong(ContactsCursorLoader.CONTACT_ID);
  }

  String getHeaderString(int position) {
    if (hasTopSection()) {
      if (position == 0) {
        return "★";
      }
      position--;
    }

    if (headers.length == 0 || counts.length == 0 || position < 0) {
      return "";
    }

    int index = -1;
    int sum = 0;
    while (sum <= position && index + 1 < counts.length) {
      sum += counts[++index];
    }
    return index >= 0 && index < headers.length ? headers[index] : "";
  }
}
