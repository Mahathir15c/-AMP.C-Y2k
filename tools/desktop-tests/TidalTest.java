package com.aura.player;

public class TidalTest {
    public static void main(String[] a) throws Exception {
        // RFC 7636 appendix B
        if (!TidalPkce.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk").equals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM")) {
            throw new AssertionError("challenge");
        }
        String v = TidalPkce.random(), u = TidalPkce.authorizeUrl(v, "st");
        if (v.length() < 43 || !u.contains("code_challenge_method=S256") || !u.contains("redirect_uri=ampc%3A%2F%2Ftidal%2Fcallback") || u.contains("secret")) {
            throw new AssertionError(u);
        }
        System.out.println("TIDAL PKCE TESTS PASSED");
    }
}
