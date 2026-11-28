/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.dialer.callingcard;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;

public class CallingCardProvider extends ContentProvider {
    public static final String AUTHORITY = "com.android.dialer.callingcard";

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        String number = uri.getLastPathSegment();
        if (number == null) return null;

        // Check the local Dialer database for the card
        String cardUri = CallingCardManager.getCardUri(getContext(), number);

        String reqPath = uri.getPath();
        if (reqPath != null && reqPath.startsWith("/data")) {
            MatrixCursor dataCursor = new MatrixCursor(new String[]{"image_bytes"});
            byte[] bytes = loadCardThumbnailBytes(cardUri, 512);
            if (bytes != null) {
                dataCursor.addRow(new Object[]{bytes});
            }
            return dataCursor;
        }

        // Return 1 row if the card exists, or an empty cursor if it doesn't
        MatrixCursor cursor = new MatrixCursor(new String[]{"has_card"});
        if (cardUri != null) {
            cursor.addRow(new Object[]{1});
        }
        return cursor;
    }

    private byte[] loadCardThumbnailBytes(String cardUri, int maxDim) {
        if (cardUri == null) return null;
        try {
            String path = cardUri.startsWith("/") ? cardUri : Uri.parse(cardUri).getPath();
            if (path == null) return null;
            File file = new File(path);
            if (!file.exists()) return null;
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            int sampleSize = 1;
            int w = bounds.outWidth;
            int h = bounds.outHeight;
            while (w > maxDim * 2 || h > maxDim * 2) {
                sampleSize *= 2;
                w /= 2;
                h /= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sampleSize;
            Bitmap bmp = BitmapFactory.decodeFile(path, opts);
            if (bmp == null) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, 85, out);
            bmp.recycle();
            return out.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (mode == null || !mode.startsWith("r")) {
            throw new SecurityException("Read-only access");
        }
        String number = uri.getLastPathSegment();
        if (number == null) {
            throw new FileNotFoundException("Missing phone number");
        }
        String cardUri = CallingCardManager.getCardUri(getContext(), number);
        if (cardUri == null) {
            throw new FileNotFoundException("No calling card for number");
        }
        String path;
        if (cardUri.startsWith("/")) {
            path = cardUri;
        } else {
            Uri parsed = Uri.parse(cardUri);
            path = parsed.getPath();
        }
        if (path == null) {
            throw new FileNotFoundException("Invalid calling card path: " + cardUri);
        }
        File file = new File(path);
        if (!file.exists()) {
            throw new FileNotFoundException("Calling card file missing: " + path);
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        String path = uri.getPath();
        if (path != null && path.startsWith("/image")) {
            return "image/*";
        }
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) { return null; }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}
