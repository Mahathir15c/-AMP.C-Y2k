package com.aura.player;

import java.net.URLEncoder;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/** 12.6: TIDAL OAuth 2.1 "authorization code + PKCE" pieces (no client secret). Desktop-tested. */
final class TidalPkce {
    /** Public identifier of the AMP.C app in the TIDAL developer dashboard. The client secret is never used. */
    static final String CLIENT_ID = "po8D3QRQwC5RIG4t";
    static final String REDIRECT = "ampc://tidal/callback";
    static final String SCOPES = "user.read playlists.read playlists.write search.read";

    static String random() {
        byte[] b = new byte[48];
        new SecureRandom().nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    static String challenge(String verifier) throws Exception {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.getBytes("US-ASCII")));
    }

    static String enc(String s) throws Exception {
        return URLEncoder.encode(s, "UTF-8");
    }

    static String authorizeUrl(String verifier, String state) throws Exception {
        return "https://login.tidal.com/authorize?response_type=code&client_id=" + enc(CLIENT_ID)
                + "&redirect_uri=" + enc(REDIRECT) + "&scope=" + enc(SCOPES)
                + "&code_challenge_method=S256&code_challenge=" + enc(challenge(verifier)) + "&state=" + enc(state);
    }
}
