package com.izzyan.sgdeliveryadmin;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.os.Build;
import android.util.Base64;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import javax.net.ssl.HttpsURLConnection;

final class AdminClient {
    static final String ALIAS = "sg_delivery_private_admin_v1";
    static final String ORIGIN = "https://sg-delivery-lta-api.onrender.com";
    private final KeyStore store;
    AdminClient() throws Exception {
        store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(ALIAS)) {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
            KeyGenParameterSpec.Builder spec = new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(true);
            if (Build.VERSION.SDK_INT >= 30) spec.setUserAuthenticationParameters(300, KeyProperties.AUTH_DEVICE_CREDENTIAL | KeyProperties.AUTH_BIOMETRIC_STRONG);
            else spec.setUserAuthenticationValidityDurationSeconds(300);
            generator.initialize(spec.build());
            generator.generateKeyPair();
        }
    }
    private byte[] publicKey() throws Exception { return store.getCertificate(ALIAS).getPublicKey().getEncoded(); }
    static String hex(byte[] data) {
        final char[] alphabet = "0123456789abcdef".toCharArray();
        char[] out = new char[data.length * 2];
        for (int i = 0; i < data.length; i++) { int b = data[i] & 255; out[i*2] = alphabet[b>>>4]; out[i*2+1] = alphabet[b&15]; }
        return new String(out);
    }
    static String digest(byte[] bytes) throws Exception { return hex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
    String fingerprint() throws Exception { return digest(publicKey()); }
    static String b64(byte[] data) { return Base64.encodeToString(data, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP); }
    JSONObject request(String operation, JSONObject payload) throws Exception {
        if (!operation.matches("status|devices|issue|revoke|unrevoke|delete")) throw new IllegalArgumentException();
        String path = "/v1/private-admin/" + operation;
        byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);
        String time = Long.toString(System.currentTimeMillis());
        byte[] random = new byte[16]; new SecureRandom().nextBytes(random);
        String nonce = hex(random);
        String message = String.join("\n", "SG-DELIVERY-ADMIN-V1","POST",path,time,nonce,digest(body));
        Signature signature = Signature.getInstance("SHA256withECDSA");
        signature.initSign((PrivateKey)store.getKey(ALIAS,null));
        signature.update(message.getBytes(StandardCharsets.UTF_8));
        HttpsURLConnection con = (HttpsURLConnection)new URL(ORIGIN+path).openConnection();
        try {
            con.setInstanceFollowRedirects(false);
            con.setConnectTimeout(20000); con.setReadTimeout(90000);
            con.setRequestMethod("POST"); con.setDoOutput(true);
            con.setRequestProperty("Content-Type","application/json");
            con.setRequestProperty("Accept","application/json");
            con.setRequestProperty("X-Admin-Key",b64(publicKey()));
            con.setRequestProperty("X-Admin-Time",time);
            con.setRequestProperty("X-Admin-Nonce",nonce);
            con.setRequestProperty("X-Admin-Proof",b64(signature.sign()));
            con.setFixedLengthStreamingMode(body.length);
            try (java.io.OutputStream out = con.getOutputStream()) { out.write(body); }
            int code=con.getResponseCode();
            if(code!=200) throw new HttpError(code);
            if(con.getContentType()==null||!con.getContentType().startsWith("application/json")) throw new HttpError(502);
            try(InputStream in=con.getInputStream(); ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] buf=new byte[4096]; int n;
                while((n=in.read(buf))!=-1){ if(out.size()+n>524288)throw new HttpError(502);out.write(buf,0,n); }
                return new JSONObject(out.toString("UTF-8"));
            }
        } finally { con.disconnect(); }
    }
    static final class HttpError extends Exception {
        final int status;
        HttpError(int status){this.status=status;}
    }
}
