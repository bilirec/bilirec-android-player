package io.github.bilirec.localplayer;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Stores user-created translation profiles without exposing saved secrets to the WebView. */
final class ReplayTranslationProfiles {
    private static final String ALIAS="replay.translation.profiles.v1", DATA="profiles_v1";
    private static final byte[] AAD="录播回放翻译配置 v1".getBytes(StandardCharsets.UTF_8);
    private static final int MAX_BYTES=256*1024, MAX_PROFILES=32;
    private final SharedPreferences preferences;
    private static final Object LOCK=new Object();
    private String loadedBlob;
    private List<ReplayTranslationProfile> profiles;

    ReplayTranslationProfiles(Context context) {
        preferences=context.getSharedPreferences("replay_translation",Context.MODE_PRIVATE);
    }

    JSONArray descriptions() throws IOException,JSONException {
        synchronized (LOCK) {
            JSONArray output=new JSONArray();
            for (ReplayTranslationProfile profile:read()) output.put(profile.describe());
            return output;
        }
    }

    ReplayTranslationProfile byRoute(String route) throws IOException {
        synchronized (LOCK) {
            for (ReplayTranslationProfile profile:read()) if (profile.route().equals(route)) return profile;
            return null;
        }
    }

    ReplayTranslationProfile draft(JSONObject input) throws IOException {
        synchronized (LOCK) {
            String id=input.optString("id");
            ReplayTranslationProfile old=id.isEmpty()?null:required(read(),id);
            return ReplayTranslationProfile.edit(input,old);
        }
    }

    String save(JSONObject input) throws IOException {
        synchronized (LOCK) {
            ReplayTranslationProfile next=draft(input);
            List<ReplayTranslationProfile> values=new ArrayList<>(read());
            for (ReplayTranslationProfile entry:values) {
                if (!entry.id.equals(next.id) && entry.name.equalsIgnoreCase(next.name))
                    throw new IllegalArgumentException("已有同名翻译配置。");
            }
            int position=find(values,next.id);
            if (position>=0) values.set(position,next);
            else {
                if (values.size()>=MAX_PROFILES) throw new IllegalArgumentException("最多可保存 32 条自定义配置。");
                values.add(next);
            }
            write(values);
            return next.id;
        }
    }

    void delete(String id) throws IOException {
        synchronized (LOCK) {
            List<ReplayTranslationProfile> values=new ArrayList<>(read());
            ReplayTranslationProfile profile=required(values,id);
            values.remove(profile);
            write(values);
        }
    }

    private List<ReplayTranslationProfile> read() throws IOException {
        String current=preferences.getString(DATA,"");
        if (current.equals(loadedBlob)) return profiles;
        List<ReplayTranslationProfile> values=new ArrayList<>();
        if (!current.isEmpty()) {
            byte[] clear=null;
            try {
                if (current.length()>MAX_BYTES*2) throw new IOException();
                byte[] payload=Base64.decode(current,Base64.NO_WRAP);
                if (payload.length<28) throw new IOException();
                Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE,key(false),new GCMParameterSpec(128,payload,0,12));
                cipher.updateAAD(AAD);
                clear=cipher.doFinal(payload,12,payload.length-12);
                JSONArray rows=new JSONArray(new String(clear,StandardCharsets.UTF_8));
                if (rows.length()>MAX_PROFILES) throw new IOException();
                for (int i=0;i<rows.length();i++) values.add(ReplayTranslationProfile.restore(rows.getJSONObject(i)));
            } catch(Exception invalid) {
                throw new IOException("无法解密本机翻译配置。");
            } finally {if (clear!=null) Arrays.fill(clear,(byte)0);}
        }
        loadedBlob=current;
        profiles=values;
        return profiles;
    }

    private void write(List<ReplayTranslationProfile> values) throws IOException {
        byte[] clear=null;
        try {
            JSONArray rows=new JSONArray();
            for (ReplayTranslationProfile value:values) rows.put(value.serialize());
            clear=rows.toString().getBytes(StandardCharsets.UTF_8);
            if (clear.length>MAX_BYTES) throw new IOException();
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE,key(true));
            cipher.updateAAD(AAD);
            byte[] iv=cipher.getIV(), encrypted=cipher.doFinal(clear);
            if (iv.length!=12) throw new IOException();
            byte[] payload=Arrays.copyOf(iv,iv.length+encrypted.length);
            System.arraycopy(encrypted,0,payload,iv.length,encrypted.length);
            String next=Base64.encodeToString(payload,Base64.NO_WRAP);
            if (!preferences.edit().putString(DATA,next).commit()) throw new IOException();
            loadedBlob=next;
            profiles=values;
        } catch(Exception failure) {
            throw new IOException("无法在本机加密保存翻译配置。");
        } finally {if (clear!=null) Arrays.fill(clear,(byte)0);}
    }

    private static SecretKey key(boolean create) throws Exception {
        KeyStore keys=KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        Key existing=keys.getKey(ALIAS,null);
        if (existing instanceof SecretKey) return (SecretKey)existing;
        if (!create) throw new IOException();
        KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }

    private static int find(List<ReplayTranslationProfile> values,String id) {
        for (int i=0;i<values.size();i++) if (values.get(i).id.equals(id)) return i;
        return -1;
    }

    private static ReplayTranslationProfile required(List<ReplayTranslationProfile> values,String id) {
        int position=find(values,id);
        if (position<0) throw new IllegalArgumentException("翻译配置已移除，请重新选择。");
        return values.get(position);
    }
}
