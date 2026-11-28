/*
 * Copyright (C) 2016 The Android Open Source Project
 * Copyright (C) 2023-2026 The LineageOS Project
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

package com.android.incallui.incall.impl;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.PagerSnapHelper;
import androidx.recyclerview.widget.RecyclerView;

import com.android.dialer.R;
import com.android.dialer.common.Assert;
import com.android.dialer.common.FragmentUtils;
import com.android.incallui.incall.protocol.InCallButtonIds;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Fragment for the horizontally scrollable in-call tools container (3x2 pages). */
public class InCallButtonGridFragment extends Fragment {

  private static final int BUTTONS_PER_PAGE = 6;

  private static final int[] BUTTON_PRIORITY_ORDER = {
    InCallButtonIds.BUTTON_MUTE,
    InCallButtonIds.BUTTON_DIALPAD,
    InCallButtonIds.BUTTON_AUDIO,
    InCallButtonIds.BUTTON_ADD_CALL,
    InCallButtonIds.BUTTON_HOLD,
    InCallButtonIds.BUTTON_SWAP,
    InCallButtonIds.BUTTON_UPGRADE_TO_VIDEO,
    InCallButtonIds.BUTTON_RECORD_CALL,
    InCallButtonIds.BUTTON_MERGE,
    InCallButtonIds.BUTTON_MANAGE_VOICE_CONFERENCE,
    InCallButtonIds.BUTTON_SWITCH_TO_SECONDARY,
    InCallButtonIds.BUTTON_SWAP_SIM,
    InCallButtonIds.BUTTON_UPGRADE_TO_RTT,
  };

  private OnButtonGridCreatedListener buttonGridListener;
  private RecyclerView toolsPager;
  private LinearLayoutManager layoutManager;
  private LinearLayout pageIndicatorLayout;
  private ToolsPagerAdapter pagerAdapter;
  private int currentPage = 0;
  private boolean dialpadShowing = false;

  public static Fragment newInstance() {
    return new InCallButtonGridFragment();
  }

  @Override
  public void onCreate(@Nullable Bundle bundle) {
    super.onCreate(bundle);
    buttonGridListener = FragmentUtils.getParent(this, OnButtonGridCreatedListener.class);
    Assert.isNotNull(buttonGridListener);
  }

  @Nullable
  @Override
  public View onCreateView(
      LayoutInflater inflater, @Nullable ViewGroup parent, @Nullable Bundle bundle) {
    View view = inflater.inflate(R.layout.incall_button_grid, parent, false);
    toolsPager = view.findViewById(R.id.incall_tools_pager);
    pageIndicatorLayout = view.findViewById(R.id.incall_tools_page_indicator);

    layoutManager =
        new LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false);
    toolsPager.setLayoutManager(layoutManager);
    toolsPager.setHasFixedSize(true);
    toolsPager.setItemAnimator(null);

    PagerSnapHelper snapHelper = new PagerSnapHelper();
    snapHelper.attachToRecyclerView(toolsPager);

    pagerAdapter = new ToolsPagerAdapter();
    toolsPager.setAdapter(pagerAdapter);

    toolsPager.addOnScrollListener(
        new RecyclerView.OnScrollListener() {
          @Override
          public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
            if (newState == RecyclerView.SCROLL_STATE_IDLE) {
              View snapView = snapHelper.findSnapView(layoutManager);
              if (snapView != null) {
                int pos = layoutManager.getPosition(snapView);
                if (pos != RecyclerView.NO_POSITION && pos != currentPage) {
                  currentPage = pos;
                  updatePageIndicators();
                }
              }
            }
          }
        });

    return view;
  }

  @Override
  public void onViewCreated(View view, @Nullable Bundle bundle) {
    super.onViewCreated(view, bundle);
    buttonGridListener.onButtonGridCreated(this);
  }

  @Override
  public void onDestroyView() {
    if (pagerAdapter != null) {
      pagerAdapter.unbindAll();
    }
    super.onDestroyView();
    buttonGridListener.onButtonGridDestroyed();
  }

  public void onInCallScreenDialpadVisibilityChange(boolean isShowing) {
    dialpadShowing = isShowing;
    if (pagerAdapter != null) {
      pagerAdapter.updateAccessibilityForDialpad();
    }
  }

  public int updateButtonStates(
      List<ButtonController> buttonControllers,
      @Nullable ButtonChooser buttonChooser,
      int voiceNetworkType,
      int phoneType) {
    if (pagerAdapter == null || buttonGridListener == null) {
      return 0;
    }

    Map<Integer, ButtonController> allowedById = new HashMap<>();
    for (ButtonController controller : buttonControllers) {
      if (controller.isAllowed()) {
        allowedById.put(controller.getInCallButtonId(), controller);
      }
    }

    // Build ordered list of all allowed buttons: fixed priority first, then any extras.
    Set<Integer> orderedIds = new LinkedHashSet<>();
    for (int id : BUTTON_PRIORITY_ORDER) {
      if (allowedById.containsKey(id)) {
        orderedIds.add(id);
      }
    }
    for (ButtonController controller : buttonControllers) {
      if (controller.isAllowed()) {
        orderedIds.add(controller.getInCallButtonId());
      }
    }

    List<Integer> orderedList = new ArrayList<>(orderedIds);
    List<List<Integer>> pages = new ArrayList<>();
    for (int i = 0; i < orderedList.size(); i += BUTTONS_PER_PAGE) {
      int end = Math.min(i + BUTTONS_PER_PAGE, orderedList.size());
      pages.add(new ArrayList<>(orderedList.subList(i, end)));
    }

    pagerAdapter.updatePages(pages, allowedById);
    if (currentPage >= pages.size()) {
      currentPage = Math.max(0, pages.size() - 1);
      toolsPager.scrollToPosition(currentPage);
    }
    updatePageIndicators();

    return orderedList.size();
  }

  private void updatePageIndicators() {
    if (pageIndicatorLayout == null || pagerAdapter == null || getContext() == null) {
      return;
    }
    int pageCount = pagerAdapter.getItemCount();
    if (pageCount <= 1) {
      pageIndicatorLayout.setVisibility(View.GONE);
      pageIndicatorLayout.removeAllViews();
      return;
    }

    pageIndicatorLayout.setVisibility(View.VISIBLE);
    pageIndicatorLayout.removeAllViews();

    float density = getResources().getDisplayMetrics().density;
    int dotSize = Math.round(5f * density);
    int activeWidth = Math.round(14f * density);
    int spacing = Math.round(6f * density);

    for (int i = 0; i < pageCount; i++) {
      View dot = new View(getContext());
      boolean isActive = (i == currentPage);
      LinearLayout.LayoutParams lp =
          new LinearLayout.LayoutParams(isActive ? activeWidth : dotSize, dotSize);
      lp.setMarginEnd(i == pageCount - 1 ? 0 : spacing);
      dot.setLayoutParams(lp);
      dot.setBackgroundResource(
          isActive ? R.drawable.incall_page_dot_active : R.drawable.incall_page_dot_inactive);
      pageIndicatorLayout.addView(dot);
    }
  }

  private final class ToolsPagerAdapter extends RecyclerView.Adapter<PageViewHolder> {

    private List<List<Integer>> pages = Collections.emptyList();
    private Map<Integer, ButtonController> controllersById = Collections.emptyMap();
    private final Set<PageViewHolder> attachedHolders = new LinkedHashSet<>();

    void updatePages(List<List<Integer>> newPages, Map<Integer, ButtonController> newControllers) {
      this.controllersById = newControllers;
      if (this.pages.equals(newPages)) {
        for (PageViewHolder holder : attachedHolders) {
          int pos = holder.getBindingAdapterPosition();
          if (pos != RecyclerView.NO_POSITION && pos < this.pages.size()) {
            bindPage(holder, pos);
          }
        }
        return;
      }

      unbindAll();
      this.pages = newPages;
      notifyDataSetChanged();
    }

    void unbindAll() {
      for (PageViewHolder holder : attachedHolders) {
        holder.unbindControllers();
      }
    }

    void updateAccessibilityForDialpad() {
      for (PageViewHolder holder : attachedHolders) {
        holder.updateAccessibility(dialpadShowing);
      }
    }

    @NonNull
    @Override
    public PageViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
      View view =
          LayoutInflater.from(parent.getContext())
              .inflate(R.layout.incall_tools_page, parent, false);
      return new PageViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull PageViewHolder holder, int position) {
      attachedHolders.add(holder);
      bindPage(holder, position);
    }

    @Override
    public void onViewAttachedToWindow(@NonNull PageViewHolder holder) {
      super.onViewAttachedToWindow(holder);
      attachedHolders.add(holder);
    }

    @Override
    public void onViewDetachedFromWindow(@NonNull PageViewHolder holder) {
      attachedHolders.remove(holder);
      super.onViewDetachedFromWindow(holder);
    }

    @Override
    public void onViewRecycled(@NonNull PageViewHolder holder) {
      attachedHolders.remove(holder);
      holder.unbindControllers();
      super.onViewRecycled(holder);
    }

    @Override
    public int getItemCount() {
      return pages.size();
    }

    private void bindPage(PageViewHolder holder, int position) {
      holder.unbindControllers();
      List<Integer> pageIds = pages.get(position);
      for (int i = 0; i < BUTTONS_PER_PAGE; i++) {
        CheckableLabeledButton slot = holder.slots[i];
        slot.jumpDrawablesToCurrentState();
        if (i < pageIds.size()) {
          ButtonController controller = controllersById.get(pageIds.get(i));
          if (controller != null) {
            controller.setButton(slot);
            slot.jumpDrawablesToCurrentState();
            holder.boundControllers.add(controller);
            continue;
          }
        }
        slot.setOnCheckedChangeListener(null);
        slot.setOnClickListener(null);
        slot.setVisibility(View.INVISIBLE);
      }
      holder.updateAccessibility(dialpadShowing);
    }
  }

  private static final class PageViewHolder extends RecyclerView.ViewHolder {

    final CheckableLabeledButton[] slots = new CheckableLabeledButton[BUTTONS_PER_PAGE];
    final List<ButtonController> boundControllers = new ArrayList<>();

    PageViewHolder(@NonNull View itemView) {
      super(itemView);
      slots[0] = itemView.findViewById(R.id.incall_tool_slot_0);
      slots[1] = itemView.findViewById(R.id.incall_tool_slot_1);
      slots[2] = itemView.findViewById(R.id.incall_tool_slot_2);
      slots[3] = itemView.findViewById(R.id.incall_tool_slot_3);
      slots[4] = itemView.findViewById(R.id.incall_tool_slot_4);
      slots[5] = itemView.findViewById(R.id.incall_tool_slot_5);
    }

    void unbindControllers() {
      for (ButtonController controller : boundControllers) {
        controller.setButton(null);
      }
      boundControllers.clear();
    }

    void updateAccessibility(boolean dialpadShowing) {
      int mode =
          dialpadShowing
              ? View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
              : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO;
      for (CheckableLabeledButton slot : slots) {
        slot.setImportantForAccessibility(mode);
      }
    }
  }

  /** Interface to let the listener know the status of the button grid. */
  public interface OnButtonGridCreatedListener {
    void onButtonGridCreated(InCallButtonGridFragment inCallButtonGridFragment);

    void onButtonGridDestroyed();

    ButtonController getButtonController(@InCallButtonIds int id);
  }
}
