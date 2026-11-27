/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.dialer.searchfragment.common;

import androidx.annotation.IntDef;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** Search filter/command scope active inside the search bar pill. */
@Retention(RetentionPolicy.SOURCE)
@IntDef({
  SearchScope.NONE,
  SearchScope.CALL,
  SearchScope.MESSAGE,
  SearchScope.EMAIL,
  SearchScope.EDIT,
  SearchScope.BIRTHDAYS,
})
public @interface SearchScope {
  int NONE = 0;
  int CALL = 1;
  int MESSAGE = 2;
  int EMAIL = 3;
  int EDIT = 4;
  int BIRTHDAYS = 5;
}
