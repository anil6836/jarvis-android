package com.anil.jarvis;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.text.TextUtils;

import java.io.File;
import java.util.List;

/**
 * 🏷️ Hands his sticker packs to WhatsApp (camera + studio build 7), the way WhatsApp's own sample app does: only
 * WhatsApp can read it (readPermission com.whatsapp.sticker.READ), only packs of 3–30 stickers, only the pack's own
 * sticker files and tray icon (no other file of Jarvis can be asked for). Read-only.
 */
public class StickerProvider extends ContentProvider {
    // (WhatsApp's column names)
    static final String ID = "sticker_pack_identifier", NAME = "sticker_pack_name", PUBLISHER = "sticker_pack_publisher", ICON = "sticker_pack_icon",
            ANDROID_LINK = "android_play_store_link", IOS_LINK = "ios_app_download_link", EMAIL = "sticker_pack_publisher_email",
            WEBSITE = "sticker_pack_publisher_website", PRIVACY = "sticker_pack_privacy_policy_website", LICENSE = "sticker_pack_license_agreement_website",
            VERSION = "image_data_version", AVOID_CACHE = "whatsapp_will_not_cache_stickers", ANIMATED = "animated_sticker_pack",
            FILE = "sticker_file_name", EMOJI = "sticker_emoji", ACCESSIBILITY = "sticker_accessibility_text";

    @Override public boolean onCreate() { return true; }

    private List<Stickers.Pack> ready() {
        List<Stickers.Pack> l = Stickers.packs(getContext());
        for (int i = l.size() - 1; i >= 0; i--) if (ExtrasSense.packProblem(l.get(i).list.size()) != null) l.remove(i);
        return l;
    }

    private Stickers.Pack pack(String id) {
        for (Stickers.Pack p : ready()) if (p.id.equals(id)) return p;
        return null;
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        List<String> seg = uri.getPathSegments();
        if (seg.isEmpty()) throw new IllegalArgumentException("unknown");
        if (seg.get(0).equals("metadata")) {
            MatrixCursor c = new MatrixCursor(new String[]{ID, NAME, PUBLISHER, ICON, ANDROID_LINK, IOS_LINK, EMAIL, WEBSITE, PRIVACY, LICENSE, VERSION, AVOID_CACHE, ANIMATED});
            for (Stickers.Pack p : ready()) {
                if (seg.size() >= 2 && !seg.get(1).equals(p.id)) continue;
                c.addRow(new Object[]{p.id, p.name, "Jarvis", "tray.png", "", "", "", "", "", "", String.valueOf(p.version), 0, 0});
            }
            return c;
        }
        if (seg.get(0).equals("stickers") && seg.size() >= 2) {
            MatrixCursor c = new MatrixCursor(new String[]{FILE, EMOJI, ACCESSIBILITY});
            Stickers.Pack p = pack(seg.get(1));
            if (p != null) for (Stickers.Sticker s : p.list)
                c.addRow(new Object[]{s.file, TextUtils.isEmpty(s.emoji) ? "🙂" : s.emoji, s.words == null || s.words.isEmpty() ? "sticker" : s.words});
            return c;
        }
        throw new IllegalArgumentException("unknown");
    }

    @Override public String getType(Uri uri) {
        List<String> seg = uri.getPathSegments();
        if (seg.isEmpty()) throw new IllegalArgumentException("unknown");
        String a = Stickers.AUTHORITY;
        switch (seg.get(0)) {
            case "metadata": return seg.size() >= 2 ? "vnd.android.cursor.item/vnd." + a + ".metadata" : "vnd.android.cursor.dir/vnd." + a + ".metadata";
            case "stickers": return "vnd.android.cursor.dir/vnd." + a + ".stickers";
            case "stickers_asset": return seg.size() >= 3 && seg.get(2).endsWith(".png") ? "image/png" : "image/webp";
            default: throw new IllegalArgumentException("unknown");
        }
    }

    @Override public AssetFileDescriptor openAssetFile(Uri uri, String mode) {
        List<String> seg = uri.getPathSegments();
        if (seg.size() != 3 || !seg.get(0).equals("stickers_asset") || !"r".equals(mode)) return null;
        String id = seg.get(1), name = seg.get(2);
        if (!ExtrasSense.validId(id) || !ExtrasSense.safeFile(name)) return null;
        Stickers.Pack p = pack(id);
        if (p == null) return null;
        boolean mine = name.equals("tray.png");
        for (Stickers.Sticker s : p.list) if (s.file.equals(name)) mine = true;
        if (!mine) return null;
        try {
            File f = new File(Stickers.dir(getContext(), id), name);
            if (!f.isFile()) return null;
            return new AssetFileDescriptor(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY), 0, AssetFileDescriptor.UNKNOWN_LENGTH);
        } catch (Exception e) {
            return null;
        }
    }

    @Override public Uri insert(Uri uri, ContentValues v) { throw new UnsupportedOperationException("read only"); }

    @Override public int delete(Uri uri, String s, String[] a) { throw new UnsupportedOperationException("read only"); }

    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException("read only"); }
}
