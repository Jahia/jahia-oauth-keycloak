package org.jahiacommunity.modules.jahiaoauth.keycloak.connector;

import com.google.common.net.HttpHeaders;
import org.apache.commons.lang.StringUtils;
import org.jahia.api.Constants;
import org.jahia.api.content.JCRTemplate;
import org.jahia.modules.jahiaauth.service.ConnectorConfig;
import org.jahia.modules.jahiaauth.service.JahiaAuthConstants;
import org.jahia.modules.jahiaauth.service.SettingsService;
import org.jahia.modules.jahiaoauth.service.JahiaOAuthService;
import org.jahia.params.valves.LogoutUrlProvider;
import org.jahia.services.sites.JahiaSite;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.decorator.JCRSiteNode;
import org.jahia.services.sites.JahiaSitesService;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.jcr.RepositoryException;
import javax.servlet.http.HttpServletRequest;

@Component(service = LogoutUrlProvider.class)
/**
 * The logout URL of this connector. The login URL comes from the framework, which reads the connect
 * action of whichever connector a site has enabled.
 */
public class KeycloakLogoutUrlProvider implements LogoutUrlProvider {
    private static final Logger logger = LoggerFactory.getLogger(KeycloakLogoutUrlProvider.class);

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

    private ConnectorConfig readConnectorConfig(String siteKey) {
        if (siteKey == null) {
            return null;
        }
        ConnectorConfig connectorConfig = settingsService.getConnectorConfig(siteKey, KeycloakConnector.KEY);
        if (connectorConfig == null) {
            logger.debug("No connector config for site {}", siteKey);
            connectorConfig = settingsService.getConnectorConfig(JahiaSitesService.SYSTEM_SITE_KEY, KeycloakConnector.KEY);
            if (connectorConfig == null) {
                logger.debug("No connector config for systemsite");
                return null;
            }
        }
        if (!connectorConfig.getBooleanProperty(JahiaAuthConstants.PROPERTY_IS_ENABLED)) {
            logger.debug("Connector config is not enabled");
            return null;
        }
        return connectorConfig;
    }

    private String getAuthorizationUrl(HttpServletRequest httpServletRequest, String siteKey, boolean startFlow) {
        ConnectorConfig connectorConfig = readConnectorConfig(siteKey);
        if (connectorConfig == null) {
            return null;
        }
        // A logout link only needs the endpoint of the identity provider. Starting a flow to build one
        // would replace the flow of a sign-in that is under way.
        return startFlow
                ? jahiaOAuthService.getAuthorizationUrl(httpServletRequest, connectorConfig, null)
                : jahiaOAuthService.getAuthorizationEndpointUrl(connectorConfig);
    }

    private static String getSiteKey(HttpServletRequest httpServletRequest, JCRTemplate jcrTemplate, JahiaSitesService jahiaSitesService) {
        try {
            return jcrTemplate.doExecuteWithSystemSessionAsUser(null, Constants.EDIT_WORKSPACE, null, systemSession -> {
                JahiaSite jahiaSite = jahiaSitesService.getSiteByServerName(httpServletRequest.getServerName(), systemSession);
                if (jahiaSite != null) {
                    return jahiaSite.getSiteKey();
                }

                jahiaSite = jahiaSitesService.getDefaultSite(systemSession);
                if (jahiaSite != null) {
                    return jahiaSite.getSiteKey();
                }
                return JahiaSitesService.SYSTEM_SITE_KEY;
            });
        } catch (RepositoryException e) {
            if (logger.isDebugEnabled()) {
                logger.debug("", e);
            }
        }
        return null;
    }

    @Override
    public boolean hasCustomLogoutUrl() {
        return true;
    }

    @Override
    public String getLogoutUrl(HttpServletRequest httpServletRequest) {
        String siteKey = getSiteKey(httpServletRequest, jcrTemplate, jahiaSitesService);
        if (StringUtils.isBlank(siteKey)) {
            return null;
        }
        ConnectorConfig connectorConfig = settingsService.getConnectorConfig(siteKey, KeycloakConnector.KEY);
        if (connectorConfig == null || connectorConfig.getProperty("logoutSSO") == null || !Boolean.parseBoolean(connectorConfig.getProperty("logoutSSO"))) {
            return null;
        }
        String authorizationUrl = getAuthorizationUrl(httpServletRequest, siteKey, false);
        if (authorizationUrl == null) {
            return null;
        }

        String scheme = httpServletRequest.getHeader(HttpHeaders.X_FORWARDED_PROTO);
        if (scheme == null) {
            scheme = httpServletRequest.getScheme();
        }
        return StringUtils.substringBeforeLast(authorizationUrl, "/") + "/logout?redirect_uri=" +
                scheme + "://" + httpServletRequest.getHeader(HttpHeaders.HOST) +
                httpServletRequest.getContextPath() + "/cms/logout";
    }
}
