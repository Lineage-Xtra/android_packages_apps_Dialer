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

package com.android.dialer.searchfragment.cp2;

import android.content.Context;
import android.content.res.Resources;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.ContactsContract.Contacts;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.view.View.OnClickListener;
import android.widget.ImageView;
import android.widget.QuickContactBadge;

import androidx.annotation.IntDef;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.android.dialer.R;
import com.android.dialer.common.Assert;
import com.android.dialer.contactphoto.ContactPhotoManager;
import com.android.dialer.lettertile.LetterTileDrawable;
import com.android.dialer.searchfragment.common.Projections;
import com.android.dialer.searchfragment.common.QueryBoldingUtil;
import com.android.dialer.searchfragment.common.RowClickListener;
import com.android.dialer.searchfragment.common.SearchCursor;
import com.android.dialer.searchfragment.common.SearchScope;
import com.android.dialer.widget.BidiTextView;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** ViewHolder for a contact row with optional inline expansion. */
public final class SearchContactViewHolder extends RecyclerView.ViewHolder
    implements OnClickListener {

  /** IntDef for the different types of actions that can be shown. */
  @Retention(RetentionPolicy.SOURCE)
  @IntDef({
    CallToAction.NONE,
    CallToAction.VOICE_CALL,
    CallToAction.VIDEO_CALL
  })
  @interface CallToAction {
    int NONE = 0;
    int VOICE_CALL = 1;
    int VIDEO_CALL = 2;
  }

  /** Callback for toggling inline expansion on a search contact row. */
  public interface ExpandListener {
    void onExpandToggled(String rowKey);
  }

  private final RowClickListener listener;
  @Nullable private final ExpandListener expandListener;
  private final View cardView;
  private final QuickContactBadge photo;
  private final BidiTextView nameOrNumberView;
  private final BidiTextView numberView;
  private final ImageView expandButton;
  private final ImageView callToActionView;
  private final View actionsContainer;
  private final View messageAction;
  private final View callHistoryAction;
  private final Context context;

  private int position;
  private long contactId;
  private Uri contactUri;
  private String name;
  private String number;
  private String label;
  private long photoId;
  private String photoUri;
  private String rowKey;
  private @SearchScope int searchScope = SearchScope.NONE;
  private @CallToAction int currentAction;

  public SearchContactViewHolder(View view, RowClickListener listener) {
    this(view, listener, null);
  }

  public SearchContactViewHolder(
      View view, RowClickListener listener, @Nullable ExpandListener expandListener) {
    super(view);
    this.listener = listener;
    this.expandListener = expandListener;
    cardView = view.findViewById(R.id.search_contact_card);
    photo = view.findViewById(R.id.photo);
    nameOrNumberView = view.findViewById(R.id.primary);
    numberView = view.findViewById(R.id.secondary);
    expandButton = view.findViewById(R.id.search_expand_button);
    callToActionView = view.findViewById(R.id.call_to_action);
    actionsContainer = view.findViewById(R.id.search_contact_actions);
    messageAction = view.findViewById(R.id.search_action_message);
    callHistoryAction = view.findViewById(R.id.search_action_call_history);
    context = view.getContext();

    cardView.setOnClickListener(this);
    expandButton.setOnClickListener(this);
    messageAction.setOnClickListener(this);
    callHistoryAction.setOnClickListener(this);
  }

  public void bind(SearchCursor cursor, String query) {
    bind(cursor, query, false, SearchScope.NONE);
  }

  /** Binds the ViewHolder with cursor data, expansion state, and active search scope. */
  public void bind(
      SearchCursor cursor, String query, boolean isExpanded, @SearchScope int searchScope) {
    this.searchScope = searchScope;
    position = cursor.getPosition();
    contactId = cursor.getLong(Projections.CONTACT_ID);
    contactUri = getContactUri(cursor);
    number = cursor.getString(Projections.PHONE_NUMBER);
    name = cursor.getString(Projections.DISPLAY_NAME);
    label = getLabel(context.getResources(), cursor);
    photoId = cursor.getLong(Projections.PHOTO_ID);
    photoUri = cursor.getString(Projections.PHOTO_URI);
    String lookupKey = cursor.getString(Projections.LOOKUP_KEY);
    rowKey = lookupKey + "|" + (number != null ? number : "") + "|" + position;

    String secondaryInfo;
    if (TextUtils.isEmpty(number)) {
      secondaryInfo = label;
    } else if (TextUtils.isEmpty(label)) {
      secondaryInfo = number;
    } else {
      secondaryInfo = context.getString(R.string.call_subject_type_and_number, label, number);
    }

    nameOrNumberView.setText(QueryBoldingUtil.getNameWithQueryBolded(query, name, context));
    numberView.setText(QueryBoldingUtil.getNumberWithQueryBolded(query, secondaryInfo));
    setCallToAction(cursor);
    updateExpandedState(isExpanded && searchScope == SearchScope.NONE);

    if (shouldShowPhoto(cursor)) {
      nameOrNumberView.setVisibility(View.VISIBLE);
      photo.setVisibility(View.VISIBLE);
      ContactPhotoManager.getInstance(context)
          .loadDialerThumbnailOrPhoto(
              photo,
              contactUri,
              photoId,
              photoUri == null ? null : Uri.parse(photoUri),
              name,
              LetterTileDrawable.TYPE_DEFAULT);
    } else {
      nameOrNumberView.setVisibility(View.GONE);
      photo.setVisibility(View.INVISIBLE);
    }
  }

  public static String buildRowKey(SearchCursor cursor) {
    String lookupKey = cursor.getString(Projections.LOOKUP_KEY);
    String num = cursor.getString(Projections.PHONE_NUMBER);
    return lookupKey + "|" + (num != null ? num : "") + "|" + cursor.getPosition();
  }

  private void updateExpandedState(boolean expanded) {
    boolean hasPhone = !TextUtils.isEmpty(number);
    expandButton.setVisibility(
        expandListener != null && searchScope == SearchScope.NONE && hasPhone
            ? View.VISIBLE
            : View.GONE);
    actionsContainer.setVisibility(expanded ? View.VISIBLE : View.GONE);

    if (expanded) {
      cardView.setBackgroundResource(R.drawable.search_contact_row_expanded_bg);
      expandButton.setImageResource(R.drawable.ic_expand_less_24);
      expandButton.setBackgroundResource(R.drawable.expand_button_active_bg);
    } else {
      TypedValue outValue = new TypedValue();
      context
          .getTheme()
          .resolveAttribute(android.R.attr.selectableItemBackground, outValue, true);
      cardView.setBackgroundResource(outValue.resourceId);

      expandButton.setImageResource(R.drawable.ic_expand_more_24);
      context
          .getTheme()
          .resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outValue, true);
      expandButton.setBackgroundResource(outValue.resourceId);
    }
  }

  // Show the contact photo next to only the first number if a contact has multiple numbers
  private boolean shouldShowPhoto(SearchCursor cursor) {
    int currentPosition = cursor.getPosition();
    String currentLookupKey = cursor.getString(Projections.LOOKUP_KEY);
    cursor.moveToPosition(currentPosition - 1);

    if (!cursor.isHeader() && !cursor.isBeforeFirst()) {
      String previousLookupKey = cursor.getString(Projections.LOOKUP_KEY);
      cursor.moveToPosition(currentPosition);
      return !TextUtils.equals(currentLookupKey, previousLookupKey);
    }
    cursor.moveToPosition(currentPosition);
    return true;
  }

  private static Uri getContactUri(Cursor cursor) {
    long id = cursor.getLong(Projections.CONTACT_ID);
    if (id == 0) {
      id = cursor.getLong(Projections.ID);
    }
    String lookupKey = cursor.getString(Projections.LOOKUP_KEY);
    return Contacts.getLookupUri(id, lookupKey);
  }

  private static String getLabel(Resources resources, Cursor cursor) {
    int numberType = cursor.getInt(Projections.PHONE_TYPE);
    String numberLabel = cursor.getString(Projections.PHONE_LABEL);

    // Returns empty label instead of "custom" if the custom label is empty.
    if (numberType == Phone.TYPE_CUSTOM && TextUtils.isEmpty(numberLabel)) {
      return "";
    }
    return (String) Phone.getTypeLabel(resources, numberType, numberLabel);
  }

  private void setCallToAction(SearchCursor cursor) {
    if (TextUtils.isEmpty(number)) {
      currentAction = CallToAction.NONE;
      callToActionView.setVisibility(View.GONE);
      callToActionView.setOnClickListener(null);
      return;
    }

    int carrierPresence = cursor.getInt(Projections.CARRIER_PRESENCE);
    if ((carrierPresence & Phone.CARRIER_PRESENCE_VT_CAPABLE) == 1) {
      currentAction = CallToAction.VIDEO_CALL;
      callToActionView.setImageResource(R.drawable.quantum_ic_videocam_vd_theme_24);
      callToActionView.setContentDescription(
          context.getString(R.string.description_search_video_call));
    } else {
      currentAction = CallToAction.VOICE_CALL;
      callToActionView.setImageResource(R.drawable.quantum_ic_call_vd_theme_24);
      callToActionView.setContentDescription(context.getString(R.string.call));
    }
    callToActionView.setVisibility(View.VISIBLE);
    callToActionView.setOnClickListener(this);
  }

  @Override
  public void onClick(View view) {
    if (view == callToActionView) {
      if (currentAction == CallToAction.VIDEO_CALL) {
        listener.placeVideoCall(number, position);
      } else if (currentAction == CallToAction.VOICE_CALL) {
        listener.placeVoiceCall(number, position);
      }
      return;
    }

    if (view == messageAction) {
      listener.sendSms(number);
      return;
    }

    if (view == callHistoryAction) {
      listener.openCallHistory(contactId, contactUri, name, number, label, photoId, photoUri);
      return;
    }

    if (searchScope != SearchScope.NONE) {
      listener.onScopedContactClicked(searchScope, contactId, contactUri, name, number, position);
      return;
    }

    if (view == expandButton || (view == cardView && expandListener != null && !TextUtils.isEmpty(number))) {
      if (expandListener != null) {
        expandListener.onExpandToggled(rowKey);
      }
      return;
    }

    if (!TextUtils.isEmpty(number)) {
      listener.placeVoiceCall(number, position);
    }
  }
}
