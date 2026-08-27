package org.jahiacommunity.modules.jahiaoauth.keycloak.connector;

import com.google.common.net.HttpHeaders;
import org.apache.commons.lang.StringUtils;
import org.jahia.api.Constants;
import org.jahia.api.content.JCRTemplate;
import org.jahia.modules.jahiaauth.service.ConnectorConfig;
import org.jahia.modules.jahiaauth.service.JahiaAuthConstants;
import org.jahia.modules.jahiaauth.service.SettingsService;
import org.jahia.modules.jahiaoauth.service.JahiaOAuthService;
import org.jahia.params.valves.LoginUrlProvider;
import org.jahia.params.valves.LogoutUrlProvider;
import org.jahia.services.sites.JahiaSite;
import org.jahia.services.sites.JahiaSitesService;
import org.jahia.utils.Url;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.jcr.RepositoryException;
import javax.servlet.RequestDispatcher;
import javax.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Component(service = {LoginUrlProvider.class, LogoutUrlProvider.class})
public class KeycloakLoginLogoutUrlProvider implements LoginUrlProvider, LogoutUrlProvider {
    private static final Logger logger = LoggerFactory.getLogger(KeycloakLoginLogoutUrlProvider.class);

    private SettingsService settingsService;
    private JahiaOAuthService jahiaOAuthService;
    private JahiaSitesService jahiaSitesService;
    private JCRTemplate jcrTemplate;

    @Reference
    private void setSettingsService(SettingsService settingsService) {
        this.settingsService = settingsService;
    }

    @Reference
    private void setJahiaOAuthService(JahiaOAuthService jahiaOAuthService) {
        this.jahiaOAuthService = jahiaOAuthService;
    }

    @Reference
    private void setJahiaSitesService(JahiaSitesService jahiaSitesService) {
        this.jahiaSitesService = jahiaSitesService;
    }

    @Reference
    private void setJcrTemplate(JCRTemplate jcrTemplate) {
        this.jcrTemplate = jcrTemplate;
    }

    private String getAuthorizationUrl(String siteKey, String sessionId) {
        if (siteKey == null) {
            return null;
        }
        ConnectorConfig connectorConfig = settingsService.getConnectorConfig(siteKey, KeycloakConnector.KEY);
        if (connectorConfig == null) {
            logger.debug("No connector config for site {}", siteKey);
            // fallback to systemsite
            connectorConfig = settingsService.getConnectorConfig(JahiaSitesService.SYSTEM_SITE_KEY, KeycloakConnector.KEY);
            if (connectorConfig == null) {
                logger.debug("No connector config for systemsite");
                // no configuration found
                return null;
            }
        }
        if (!connectorConfig.getBooleanProperty(JahiaAuthConstants.PROPERTY_IS_ENABLED)) {
            logger.debug("Connector config is not enabled");
            return null;
        }
        return jahiaOAuthService.getAuthorizationUrl(connectorConfig, sessionId, null);
    }

    @Override
    public boolean hasCustomLoginUrl() {
        return true;
    }

    /**
     * The site values this provider needs, read while the JCR session that owns the node is still open.
     */
    private static final class SiteContext {
        private final String siteKey;
        private final String primaryServerName;
        private final List<String> declaredServerNames;

        private SiteContext(String siteKey, String primaryServerName, List<String> declaredServerNames) {
            this.siteKey = siteKey;
            this.primaryServerName = primaryServerName;
            this.declaredServerNames = declaredServerNames;
        }
    }

    /**
     * Resolve the site this request is served for, and read the values needed from it.
     * <p>
     * Every value is read inside the callback, on purpose. {@link JCRTemplate} logs the session out when the callback
     * returns, and a {@code JahiaSite} carried out of it reads a node whose session is closed, so each read answers
     * null after logging a repository error. The site chain is the one this provider has always used: the site
     * matching the requested server name, then the default site, then the system site.
     *
     * @return the values read, or null when no site could be resolved
     */
    private static SiteContext resolveSiteContext(HttpServletRequest httpServletRequest, JCRTemplate jcrTemplate, JahiaSitesService jahiaSitesService) {
        try {
            return jcrTemplate.doExecuteWithSystemSessionAsUser(null, Constants.EDIT_WORKSPACE, null, systemSession -> {
                JahiaSite jahiaSite = jahiaSitesService.getSiteByServerName(httpServletRequest.getServerName(), systemSession);
                if (jahiaSite == null) {
                    jahiaSite = jahiaSitesService.getDefaultSite(systemSession);
                }
                if (jahiaSite == null) {
                    jahiaSite = jahiaSitesService.getSiteByKey(JahiaSitesService.SYSTEM_SITE_KEY, systemSession);
                }
                if (jahiaSite == null) {
                    return null;
                }
                List<String> declared = jahiaSite.getAllServerNames();
                return new SiteContext(jahiaSite.getSiteKey(), jahiaSite.getServerName(),
                        declared != null ? new ArrayList<>(declared) : Collections.emptyList());
            });
        } catch (RepositoryException e) {
            if (logger.isDebugEnabled()) {
                logger.debug("", e);
            }
        }
        return null;
    }

    private static String getSiteKey(HttpServletRequest httpServletRequest, JCRTemplate jcrTemplate, JahiaSitesService jahiaSitesService) {
        SiteContext siteContext = resolveSiteContext(httpServletRequest, jcrTemplate, jahiaSitesService);
        return siteContext != null ? siteContext.siteKey : null;
    }

    /**
     * The server name the logout redirect is built on.
     * <p>
     * The Host header is a value the caller chose, so it selects a name rather than supplying one: a header naming a
     * server name the site declares yields that declared name, and any other header yields the site's own name. The
     * value returned is therefore always one an administrator registered, which is what keeps the userinfo and port
     * fields of the header out of the redirect. The port is added afterwards from the port the request arrived on.
     *
     * @param declaredNames every server name the site accepts, primary and aliases
     * @param primaryName   the site's own name, used when the header names something else
     * @return a server name the site declares, or null when the site declares none to fall back to
     */
    static String resolveRedirectHost(String requestedHost, List<String> declaredNames, String primaryName) {
        String requestedName = hostName(requestedHost);
        if (requestedName != null && declaredNames != null) {
            for (String declared : declaredNames) {
                if (requestedName.equalsIgnoreCase(StringUtils.trim(declared))) {
                    return StringUtils.trim(declared);
                }
            }
        }
        return StringUtils.trimToNull(primaryName);
    }

    /**
     * The name part of a Host header, without the port. An IPv6 literal keeps its brackets, which is how a server name
     * is written in that form, and its colons are inside them.
     */
    private static String hostName(String host) {
        String trimmed = StringUtils.trimToNull(host);
        if (trimmed == null) {
            return null;
        }
        if (trimmed.startsWith("[")) {
            int end = trimmed.indexOf(']');
            return end > 0 ? trimmed.substring(0, end + 1) : null;
        }
        return StringUtils.trimToNull(StringUtils.substringBefore(trimmed, ":"));
    }

    /**
     * The scheme the logout redirect is built on.
     * <p>
     * A request that arrived over TLS keeps https, whatever a header says, so the header can raise the scheme and never
     * lower it. Otherwise X-Forwarded-Proto is read only when it names one of the two schemes this redirect uses,
     * because a proxy may have set it and a caller may equally have sent it.
     */
    static String resolveRedirectScheme(String forwardedProto, String requestScheme, boolean requestIsSecure) {
        if (requestIsSecure) {
            return "https";
        }
        String proto = StringUtils.trimToEmpty(forwardedProto);
        if ("https".equalsIgnoreCase(proto) || "http".equalsIgnoreCase(proto)) {
            return StringUtils.lowerCase(proto);
        }
        return requestScheme;
    }

    /**
     * Assemble the logout URL. Kept separate from the request so that it can be measured without a container.
     */
    static String buildLogoutUrl(String authorizationUrl, String origin, String contextPath) {
        return StringUtils.substringBeforeLast(authorizationUrl, "/") + "/logout?redirect_uri=" + origin
                + StringUtils.defaultString(contextPath) + "/cms/logout";
    }

    @Override
    public String getLoginUrl(HttpServletRequest httpServletRequest) {
        String siteKey = getSiteKey(httpServletRequest, jcrTemplate, jahiaSitesService);
        logger.debug("Get login url for site {}", siteKey);
        String authorizationUrl = getAuthorizationUrl(siteKey, httpServletRequest.getRequestedSessionId());
        logger.debug("AuthorizationURL: {}", authorizationUrl);
        if (authorizationUrl == null) {
            return null;
        }

        // save the requestUri in the session
        String originalRequestUri = (String) httpServletRequest.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
        if (originalRequestUri == null) {
            originalRequestUri = httpServletRequest.getRequestURI();
        }
        httpServletRequest.getSession(false).setAttribute(KeycloakCallbackAction.SESSION_REQUEST_URI, originalRequestUri);
        // redirect to SSO
        return authorizationUrl;
    }

    @Override
    public boolean hasCustomLogoutUrl() {
        return true;
    }

    @Override
    public String getLogoutUrl(HttpServletRequest httpServletRequest) {
        SiteContext siteContext = resolveSiteContext(httpServletRequest, jcrTemplate, jahiaSitesService);
        if (siteContext == null || StringUtils.isBlank(siteContext.siteKey)) {
            return null;
        }
        String siteKey = siteContext.siteKey;
        ConnectorConfig connectorConfig = settingsService.getConnectorConfig(siteKey, KeycloakConnector.KEY);
        if (connectorConfig == null || connectorConfig.getProperty("logoutSSO") == null || !Boolean.parseBoolean(connectorConfig.getProperty("logoutSSO"))) {
            return null;
        }
        String authorizationUrl = getAuthorizationUrl(siteKey, httpServletRequest.getRequestedSessionId());
        if (authorizationUrl == null) {
            return null;
        }

        String serverName = resolveRedirectHost(httpServletRequest.getHeader(HttpHeaders.HOST),
                siteContext.declaredServerNames, siteContext.primaryServerName);
        if (serverName == null) {
            logger.warn("Site {} declares no server name, so no logout redirect can be built for it", siteKey);
            return null;
        }
        String scheme = resolveRedirectScheme(httpServletRequest.getHeader(HttpHeaders.X_FORWARDED_PROTO),
                httpServletRequest.getScheme(), httpServletRequest.isSecure());
        return buildLogoutUrl(authorizationUrl, Url.getServer(scheme, serverName, httpServletRequest.getServerPort()),
                httpServletRequest.getContextPath());
    }
}
