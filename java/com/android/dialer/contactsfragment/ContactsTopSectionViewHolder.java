/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.dialer.contactsfragment;

import android.content.Context;
import android.net.Uri;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.QuickContactBadge;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.android.dialer.R;
import com.android.dialer.contactsfragment.ContactsFragment.OnContactSelectedListener;
import com.android.dialer.glidephotomanager.GlidePhotoManagerComponent;
import com.android.dialer.glidephotomanager.PhotoInfo;
import com.android.dialer.util.DialerUtils;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** Top section inside the Contacts sheet showing upcoming events, plus the Favorites carousel adapter. */
final class ContactsTopSectionViewHolder extends RecyclerView.ViewHolder {

  static final class FavoriteContactItem {
    final long contactId;
    final Uri contactUri;
    final String name;
    final long photoId;
    final Uri photoUri;

    FavoriteContactItem(
        long contactId, Uri contactUri, String name, long photoId, Uri photoUri) {
      this.contactId = contactId;
      this.contactUri = contactUri;
      this.name = name;
      this.photoId = photoId;
      this.photoUri = photoUri;
    }

    @Override
    public boolean equals(Object o) {
      if (this == o) {
        return true;
      }
      if (!(o instanceof FavoriteContactItem)) {
        return false;
      }
      FavoriteContactItem other = (FavoriteContactItem) o;
      return contactId == other.contactId
          && photoId == other.photoId
          && Objects.equals(contactUri, other.contactUri)
          && Objects.equals(name, other.name)
          && Objects.equals(photoUri, other.photoUri);
    }

    @Override
    public int hashCode() {
      return Objects.hash(contactId, contactUri, name, photoId, photoUri);
    }
  }

  static final class UpcomingEventItem {
    final long contactId;
    final Uri contactUri;
    final String labelText;

    UpcomingEventItem(long contactId, Uri contactUri, String labelText) {
      this.contactId = contactId;
      this.contactUri = contactUri;
      this.labelText = labelText;
    }

    @Override
    public boolean equals(Object o) {
      if (this == o) {
        return true;
      }
      if (!(o instanceof UpcomingEventItem)) {
        return false;
      }
      UpcomingEventItem other = (UpcomingEventItem) o;
      return contactId == other.contactId
          && Objects.equals(contactUri, other.contactUri)
          && Objects.equals(labelText, other.labelText);
    }

    @Override
    public int hashCode() {
      return Objects.hash(contactId, contactUri, labelText);
    }
  }

  private final ViewGroup eventsContainer;
  private final OnContactSelectedListener listener;

  ContactsTopSectionViewHolder(View itemView, OnContactSelectedListener listener) {
    super(itemView);
    this.listener = listener;
    eventsContainer = itemView.findViewById(R.id.contacts_events_container);
  }

  void bind(List<UpcomingEventItem> events) {
    eventsContainer.removeAllViews();
    if (events == null || events.isEmpty()) {
      eventsContainer.setVisibility(View.GONE);
    } else {
      eventsContainer.setVisibility(View.VISIBLE);
      LayoutInflater inflater = LayoutInflater.from(itemView.getContext());
      for (UpcomingEventItem event : events) {
        TextView tv =
            (TextView)
                inflater.inflate(android.R.layout.simple_list_item_1, eventsContainer, false);
        tv.setText(event.labelText);
        tv.setTextSize(15);
        tv.setTextColor(DialerUtils.resolveColor(itemView.getContext(), android.R.attr.textColorPrimary));
        TypedValue outValue = new TypedValue();
        itemView
            .getContext()
            .getTheme()
            .resolveAttribute(android.R.attr.selectableItemBackground, outValue, true);
        tv.setBackgroundResource(outValue.resourceId);
        tv.setPaddingRelative(
            dpToPx(itemView.getContext(), 20),
            dpToPx(itemView.getContext(), 10),
            dpToPx(itemView.getContext(), 20),
            dpToPx(itemView.getContext(), 10));
        tv.setMinHeight(0);
        tv.setOnClickListener(
            v -> {
              if (event.contactUri != null) {
                listener.onContactSelected(null, event.contactUri, event.contactId);
              }
            });
        eventsContainer.addView(tv);
      }
    }
  }

  private static int dpToPx(Context context, int dp) {
    return Math.round(dp * context.getResources().getDisplayMetrics().density);
  }

  static final class FavoritesCarouselAdapter
      extends RecyclerView.Adapter<FavoritesCarouselAdapter.FavHolder> {

    private final Context context;
    private final OnContactSelectedListener listener;
    private List<FavoriteContactItem> items = Collections.emptyList();

    FavoritesCarouselAdapter(Context context, OnContactSelectedListener listener) {
      this.context = context;
      this.listener = listener;
    }

    void setItems(List<FavoriteContactItem> items) {
      if (this.items.equals(items)) {
        return;
      }
      this.items = items;
      notifyDataSetChanged();
    }

    @NonNull
    @Override
    public FavHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
      View view =
          LayoutInflater.from(context).inflate(R.layout.contacts_favorite_item, parent, false);
      int availableWidth =
          parent.getMeasuredWidth() > 0
              ? parent.getMeasuredWidth()
              : context.getResources().getDisplayMetrics().widthPixels;
      ViewGroup.LayoutParams lp = view.getLayoutParams();
      if (lp != null && availableWidth > 0) {
        lp.width = availableWidth / 4;
        view.setLayoutParams(lp);
      }
      return new FavHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull FavHolder holder, int position) {
      FavoriteContactItem item = items.get(position);
      holder.name.setText(item.name);
      GlidePhotoManagerComponent.get(context)
          .glidePhotoManager()
          .loadQuickContactBadge(
              holder.photo,
              PhotoInfo.newBuilder()
                  .setPhotoId(item.photoId)
                  .setPhotoUri(item.photoUri != null ? item.photoUri.toString() : "")
                  .setName(item.name)
                  .setLookupUri(item.contactUri != null ? item.contactUri.toString() : "")
                  .build());
      holder.itemView.setOnClickListener(
          v -> listener.onContactSelected(holder.photo, item.contactUri, item.contactId));
    }

    @Override
    public int getItemCount() {
      return items.size();
    }

    static final class FavHolder extends RecyclerView.ViewHolder {
      final QuickContactBadge photo;
      final TextView name;

      FavHolder(View itemView) {
        super(itemView);
        photo = itemView.findViewById(R.id.favorite_photo);
        name = itemView.findViewById(R.id.favorite_name);
      }
    }
  }
}
