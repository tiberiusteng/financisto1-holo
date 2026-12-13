package tw.tib.financisto.utils;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Log;

import androidx.documentfile.provider.DocumentFile;
import androidx.preference.PreferenceManager;

import com.dropbox.core.DbxDownloader;
import com.dropbox.core.v2.files.FileMetadata;
import com.google.android.gms.auth.api.signin.GoogleSignIn;
import com.google.api.client.http.HttpResponse;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import tw.tib.financisto.R;
import tw.tib.financisto.export.Export;
import tw.tib.financisto.export.drive.GoogleDriveRESTClient;
import tw.tib.financisto.export.dropbox.Dropbox;

/**
 * Exports the app settings (default shared preferences) to a JSON file and imports them back,
 * independently of the database backup.
 */
public class PreferencesBackup {
    private static final String TAG = "PreferencesBackup";

    public static final String MIME_TYPE = "application/json";
    public static final String FILENAME = "preferences.json";

    private static final String FORMAT = "financisto-preferences";
    private static final int FORMAT_VERSION = 1;

    // Secrets and device-specific values that must not travel with the settings file
    private static final Set<String> EXCLUDED_KEYS = new HashSet<>(Arrays.asList(
            "dropbox_auth_token",
            "dropbox_authorize",
            "database_backup_folder",
            "last_account_id",
            "last_autobackup_check"
    ));

    // One-time migration flags and runtime state
    private static final String[] EXCLUDED_PREFIXES = {
            "should_",
            "auto_backup_failed_"
    };

    public static boolean isExcluded(String key) {
        if (EXCLUDED_KEYS.contains(key)) return true;
        for (String prefix : EXCLUDED_PREFIXES) {
            if (key.startsWith(prefix)) return true;
        }
        return false;
    }

    public static int backup(Context context) throws Exception {
        Uri backupFolderUri = Uri.parse(Export.getBackupFolder());
        String backupFolderId = DocumentsContract.getTreeDocumentId(backupFolderUri);
        Uri dirUri = DocumentsContract.buildDocumentUriUsingTree(backupFolderUri, backupFolderId);
        Uri backupFileUri = DocumentsContract.buildDocumentUriUsingTree(backupFolderUri, backupFolderId + "/" + FILENAME);
        DocumentFile backupFile = DocumentFile.fromSingleUri(context, backupFileUri);
        if (!backupFile.exists()) {
            backupFileUri = DocumentsContract.createDocument(context.getContentResolver(), dirUri, MIME_TYPE, FILENAME);
        }

        int count = backupTo(context, backupFileUri);
        if (MyPreferences.isDropboxAuthorized()) {
            Export.uploadBackupFileToDropbox(context, backupFileUri);
        }
        if (GoogleSignIn.getLastSignedInAccount(context) != null) {
            Export.uploadBackupFileToGoogleDrive(context, backupFileUri, MIME_TYPE);
        }

        return count;
    }

    public static int backupTo(Context context, Uri uri) throws IOException, JSONException {
        SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(context);
        Map<String, ?> all = new TreeMap<>(sp.getAll());

        JSONObject prefs = new JSONObject();
        int count = 0;
        for (Map.Entry<String, ?> e : all.entrySet()) {
            String key = e.getKey();
            Object value = e.getValue();
            if (isExcluded(key) || value == null) continue;

            JSONObject item = new JSONObject();
            if (value instanceof Boolean) {
                item.put("type", "boolean");
                item.put("value", value);
            } else if (value instanceof Integer) {
                item.put("type", "int");
                item.put("value", value);
            } else if (value instanceof Long) {
                item.put("type", "long");
                item.put("value", value);
            } else if (value instanceof Float) {
                item.put("type", "float");
                item.put("value", ((Float) value).doubleValue());
            } else if (value instanceof String) {
                item.put("type", "string");
                item.put("value", value);
            } else if (value instanceof Set) {
                JSONArray arr = new JSONArray();
                for (Object s : (Set<?>) value) arr.put(String.valueOf(s));
                item.put("type", "string_set");
                item.put("value", arr);
            } else {
                continue;
            }
            prefs.put(key, item);
            count++;
        }

        JSONObject root = new JSONObject();
        root.put("format", FORMAT);
        root.put("format_version", FORMAT_VERSION);
        root.put("package", context.getPackageName());
        root.put("preferences", prefs);

        try (OutputStream out = context.getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IOException("Cannot open " + uri);
            out.write(root.toString(2).getBytes(StandardCharsets.UTF_8));
        }
        return count;
    }

    public static int restore(Context context) throws Exception {
        Uri backupFolderUri = Uri.parse(Export.getBackupFolder());
        String backupFolderId = DocumentsContract.getTreeDocumentId(backupFolderUri);
        Uri dirUri = DocumentsContract.buildDocumentUriUsingTree(backupFolderUri, backupFolderId);
        Uri backupFileUri = DocumentsContract.buildDocumentUriUsingTree(backupFolderUri, backupFolderId + "/" + FILENAME);
        DocumentFile backupFile = DocumentFile.fromSingleUri(context, backupFileUri);
        boolean haveFile = true;
        if (!backupFile.exists()) {
            haveFile = false;

            if (GoogleSignIn.getLastSignedInAccount(context) != null) {
                try {
                    GoogleDriveRESTClient gdrive = new GoogleDriveRESTClient(context);
                    String fileId = gdrive.getBackupFileID(FILENAME);
                    if (fileId != null) {
                        HttpResponse resp = gdrive.getFile(fileId);
                        Uri targetFileUri = DocumentsContract.createDocument(context.getContentResolver(),
                                dirUri, MIME_TYPE, FILENAME);
                        OutputStream outputStream = context.getContentResolver().openOutputStream(targetFileUri);
                        resp.download(outputStream);
                        outputStream.close();
                        haveFile = true;
                    }
                } catch (Exception e) {
                    Log.e(TAG, "downloading from Google Drive failed", e);
                }
            }

            if (!haveFile && MyPreferences.isDropboxDownloadPictures()) {
                try {
                    Dropbox dropbox = new Dropbox(context);
                    DbxDownloader<FileMetadata> resp = dropbox.getBackupFile(FILENAME);
                    Uri targetFileUri = DocumentsContract.createDocument(context.getContentResolver(),
                            dirUri, MIME_TYPE, FILENAME);
                    OutputStream outputStream = context.getContentResolver().openOutputStream(targetFileUri);
                    resp.download(outputStream);
                    outputStream.close();
                    haveFile = true;
                } catch (Exception e) {
                    Log.e(TAG, "downloading from Dropbox failed", e);
                }
            }
        }
        if (haveFile) {
            return restoreFrom(context, backupFileUri);
        }
        else {
            throw new Exception(context.getString(R.string.preferences_backup_file_not_found));
        }
    }

    public static int restoreFrom(Context context, Uri uri) throws IOException, JSONException {
        String text;
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("Cannot open " + uri);
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) buf.write(b, 0, n);
            text = buf.toString("UTF-8");
        }

        JSONObject root = new JSONObject(text);
        if (!FORMAT.equals(root.optString("format"))) {
            throw new JSONException("Not a Financisto settings file");
        }
        JSONObject prefs = root.getJSONObject("preferences");

        SharedPreferences.Editor editor = PreferenceManager.getDefaultSharedPreferences(context).edit();
        int count = 0;
        Iterator<String> keys = prefs.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (isExcluded(key)) continue;
            JSONObject item = prefs.getJSONObject(key);
            String type = item.getString("type");
            switch (type) {
                case "boolean":
                    editor.putBoolean(key, item.getBoolean("value"));
                    break;
                case "int":
                    editor.putInt(key, item.getInt("value"));
                    break;
                case "long":
                    editor.putLong(key, item.getLong("value"));
                    break;
                case "float":
                    editor.putFloat(key, (float) item.getDouble("value"));
                    break;
                case "string":
                    editor.putString(key, item.getString("value"));
                    break;
                case "string_set":
                    JSONArray arr = item.getJSONArray("value");
                    Set<String> set = new HashSet<>();
                    for (int i = 0; i < arr.length(); i++) set.add(arr.getString(i));
                    editor.putStringSet(key, set);
                    break;
                default:
                    continue;
            }
            count++;
        }
        if (!editor.commit()) throw new IOException("Failed to save settings");
        return count;
    }
}
