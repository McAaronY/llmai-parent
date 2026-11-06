package com.yangyun.llmai.ai.tool.builtin;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Base64;

public class WeatherHeFeng {
    private final static String SINGER = "EdDSA";
    private final static String KID = "TGGVDXCWBV";
    private final static String PROJECT_ID = "3DKTPHK4X4";
    private final static String DEVOLPER_ID = "Q1482126EE";
    private final static String PRIVATE_KEY =
            "MC4CAQAwBQYDK2VwBCIEIGlPRTJUbsJUrLqQs5Cgs1ZQWi37sUjIRC9SdoLYBQGm";


    /**
     * 获取和风token
     */
    public static String getHeFengToken() {
        byte[] privateKeyBytes = Base64.getDecoder().decode(PRIVATE_KEY);
        PKCS8EncodedKeySpec keySpec = new PKCS8EncodedKeySpec(privateKeyBytes);
        KeyFactory keyFactory;
        try {
            keyFactory = KeyFactory.getInstance("EdDSA");
            PrivateKey privateKey = keyFactory.generatePrivate(keySpec);
            String headerJson = "{\"alg\": \"EdDSA\", \"kid\": \"" + KID + "\"}";
            System.out.println(headerJson);
            long iat = ZonedDateTime.now(ZoneOffset.UTC).toEpochSecond() - 30;
            long exp = iat + 900;
            String payloadJson = "{\"iss\": \"" + DEVOLPER_ID + "\", \"sub\": \"" + PROJECT_ID
                    + "\", \"iat\": " + iat + ", \"exp\": " + exp + "}";
            System.out.println(payloadJson);
            String headerEncoded = Base64.getUrlEncoder()
                    .encodeToString(headerJson.getBytes(StandardCharsets.UTF_8));
            String payloadEncoded = Base64.getUrlEncoder()
                    .encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
            String data = headerEncoded + "." + payloadEncoded;
            Signature signer = Signature.getInstance("EdDSA");
            signer.initSign(privateKey);
            signer.update(data.getBytes(StandardCharsets.UTF_8));
            byte[] signature = signer.sign();
            String signatureEncoded = Base64.getUrlEncoder().encodeToString(signature);
            String jwt = data + "." + signatureEncoded;
            System.out.println("Signature:\n" + signatureEncoded);
            System.out.println("JWT:\n" + jwt);
            return jwt;
        } catch (Exception e) {
            e.printStackTrace();
        }
        return null;
    }

    // public static void main(String[] args) throws NoSuchAlgorithmException,
    // InvalidKeySpecException, SignatureException, InvalidKeyException {
    // getHeFengToken();
    // }


}
