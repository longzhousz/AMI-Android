package com.longzhousz.ami.data;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Objects;

/** The provider's separate UID can grant access and its process only loads the test APK. */
public final class LocalPlaybackFixtureProvider extends ContentProvider {
    static final String AUTHORITY = "com.longzhousz.ami.test.local-playback-fixture";

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Context owner = Objects.requireNonNull(getContext());
        String recipient = getCallingPackage();
        Uri uri = Uri.parse(Objects.requireNonNull(arg));
        if (!"com.longzhousz.ami".equals(recipient) || !AUTHORITY.equals(uri.getAuthority())) {
            throw new SecurityException("Unexpected fixture caller or authority");
        }

        int read = Intent.FLAG_GRANT_READ_URI_PERMISSION;
        switch (method) {
            case "grant":
                int prefix = extras != null && extras.getBoolean("tree") ? Intent.FLAG_GRANT_PREFIX_URI_PERMISSION : 0;
                owner.grantUriPermission(recipient, uri, read | prefix);
                break;
            case "revoke":
                owner.revokeUriPermission(recipient, uri, read);
                break;
            default:
                throw new IllegalArgumentException("Unknown fixture operation");
        }
        return Bundle.EMPTY;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) {
            throw new FileNotFoundException("Read-only fixture");
        }
        // Preparation needs a readable descriptor. The test captures playback at submission.
        File file = new File(Objects.requireNonNull(getContext()).getCacheDir(), "local-playback-fixture");
        if (!file.exists()) {
            try (FileOutputStream output = new FileOutputStream(file)) {
                output.write(0);
            } catch (IOException failure) {
                throw new FileNotFoundException("Fixture audio unavailable");
            }
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return "audio/flac";
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }
}
