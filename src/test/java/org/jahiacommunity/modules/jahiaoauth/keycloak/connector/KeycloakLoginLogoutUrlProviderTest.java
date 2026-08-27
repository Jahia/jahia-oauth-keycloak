package org.jahiacommunity.modules.jahiaoauth.keycloak.connector;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.jahiacommunity.modules.jahiaoauth.keycloak.connector.KeycloakLoginLogoutUrlProvider.buildLogoutUrl;
import static org.jahiacommunity.modules.jahiaoauth.keycloak.connector.KeycloakLoginLogoutUrlProvider.resolveRedirectHost;
import static org.jahiacommunity.modules.jahiaoauth.keycloak.connector.KeycloakLoginLogoutUrlProvider.resolveRedirectScheme;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * The logout URL is assembled from three decisions: which server name it names, which scheme it uses, and how the
 * pieces are joined. These cover each one.
 */
public class KeycloakLoginLogoutUrlProviderTest {

    private static final List<String> DECLARED = Arrays.asList("www.example.com", "example.com");

    // ── the server name ──────────────────────────────────────────────────────────────────────────

    @Test
    public void aDeclaredNameIsTheOneReturned() {
        assertEquals("www.example.com", resolveRedirectHost("www.example.com", DECLARED, "www.example.com"));
    }

    @Test
    public void aDeclaredAliasIsKeptRatherThanReplacedByThePrimaryName() {
        assertEquals("example.com", resolveRedirectHost("example.com", DECLARED, "www.example.com"));
    }

    @Test
    public void thePortOfTheHeaderNeverReachesTheResult() {
        assertEquals("example.com", resolveRedirectHost("example.com:8443", DECLARED, "www.example.com"));
    }

    @Test
    public void aDeclaredNameIsMatchedWhateverTheCaseOfTheHeader() {
        assertEquals("www.example.com", resolveRedirectHost("WWW.Example.COM", DECLARED, "other.example"));
    }

    @Test
    public void anythingElseYieldsTheSiteOwnName() {
        assertEquals("www.example.com", resolveRedirectHost("other.example", DECLARED, "www.example.com"));
        assertEquals("www.example.com", resolveRedirectHost("other.example:80", DECLARED, "www.example.com"));
    }

    @Test
    public void aNameThatOnlyResemblesADeclaredOneYieldsTheSiteOwnName() {
        assertEquals("www.example.com", resolveRedirectHost("example.com.other.example", DECLARED, "www.example.com"));
        assertEquals("www.example.com", resolveRedirectHost("notexample.com", DECLARED, "www.example.com"));
    }

    @Test
    public void nothingBeyondTheNameSurvives() {
        // whatever follows the name is the header's own business, and the result is the declared spelling
        assertEquals("example.com", resolveRedirectHost("example.com:80@other.example", DECLARED, "www.example.com"));
    }

    @Test
    public void anIpv6LiteralIsMatchedOnItsBracketedNameAndNotCutAtItsFirstColon() {
        List<String> declared = Collections.singletonList("[::1]");
        assertEquals("[::1]", resolveRedirectHost("[::1]:8080", declared, "www.example.com"));
        assertEquals("www.example.com", resolveRedirectHost("[2001:db8::1]:8080", declared, "www.example.com"));
    }

    @Test
    public void anAbsentOrEmptyHeaderYieldsTheSiteOwnName() {
        assertEquals("www.example.com", resolveRedirectHost(null, DECLARED, "www.example.com"));
        assertEquals("www.example.com", resolveRedirectHost("  ", DECLARED, "www.example.com"));
    }

    @Test
    public void aSiteThatDeclaresNoNameYieldsNothing() {
        assertNull(resolveRedirectHost("other.example", Collections.emptyList(), null));
        assertNull(resolveRedirectHost("other.example", null, "  "));
    }

    // ── the scheme ───────────────────────────────────────────────────────────────────────────────

    @Test
    public void aRequestOverTlsKeepsHttpsWhateverTheHeaderSays() {
        assertEquals("https", resolveRedirectScheme("http", "https", true));
        assertEquals("https", resolveRedirectScheme(null, "https", true));
    }

    @Test
    public void theHeaderCanRaiseTheSchemeForARequestThatArrivedInClear() {
        assertEquals("https", resolveRedirectScheme("https", "http", false));
        assertEquals("http", resolveRedirectScheme("HTTP", "http", false));
        assertEquals("https", resolveRedirectScheme(" https ", "http", false));
    }

    @Test
    public void anyOtherHeaderValueLeavesTheRequestSchemeInPlace() {
        assertEquals("http", resolveRedirectScheme("javascript", "http", false));
        assertEquals("http", resolveRedirectScheme("https, http", "http", false));
        assertEquals("http", resolveRedirectScheme(null, "http", false));
        assertEquals("http", resolveRedirectScheme("", "http", false));
    }

    // ── the assembly ─────────────────────────────────────────────────────────────────────────────

    @Test
    public void theLogoutUrlKeepsTheProviderPathAndAppendsTheReturnAddress() {
        assertEquals("https://idp.example/realms/master/protocol/openid-connect/logout"
                        + "?redirect_uri=https://www.example.com/cms/logout",
                buildLogoutUrl("https://idp.example/realms/master/protocol/openid-connect/auth",
                        "https://www.example.com", ""));
    }

    @Test
    public void theLogoutUrlCarriesTheContextPathWhenThereIsOne() {
        assertEquals("https://idp.example/realms/master/protocol/openid-connect/logout"
                        + "?redirect_uri=https://www.example.com:8443/jahia/cms/logout",
                buildLogoutUrl("https://idp.example/realms/master/protocol/openid-connect/auth",
                        "https://www.example.com:8443", "/jahia"));
    }

    @Test
    public void theLogoutUrlToleratesAnAbsentContextPath() {
        assertEquals("https://idp.example/protocol/logout?redirect_uri=http://www.example.com/cms/logout",
                buildLogoutUrl("https://idp.example/protocol/auth", "http://www.example.com", null));
    }
}
