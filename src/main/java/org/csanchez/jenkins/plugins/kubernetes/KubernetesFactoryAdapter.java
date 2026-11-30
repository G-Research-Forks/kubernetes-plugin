package org.csanchez.jenkins.plugins.kubernetes;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.logging.Level.FINE;
import static java.util.logging.Level.WARNING;

import com.cloudbees.plugins.credentials.CredentialsMatchers;
import com.cloudbees.plugins.credentials.CredentialsProvider;
import com.cloudbees.plugins.credentials.common.StandardCredentials;
import com.google.common.base.Suppliers;
import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.ProxyConfiguration;
import hudson.Util;
import hudson.model.ItemGroup;
import hudson.security.ACL;
import hudson.util.Secret;
import io.fabric8.kubernetes.client.Config;
import io.fabric8.kubernetes.client.ConfigBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.logging.Logger;
import jenkins.authentication.tokens.api.AuthenticationTokens;
import jenkins.model.Jenkins;
import jenkins.util.SystemProperties;
import org.apache.commons.lang.StringUtils;
import org.jenkinsci.plugins.kubernetes.auth.KubernetesAuth;
import org.jenkinsci.plugins.kubernetes.auth.KubernetesAuthConfig;
import org.jenkinsci.plugins.kubernetes.auth.KubernetesAuthException;
import org.jenkinsci.plugins.kubernetes.auth.impl.KubernetesAuthToken;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * @author <a href="mailto:nicolas.deloof@gmail.com">Nicolas De Loof</a>
 *
 * This class has been deprecated. You should use KubernetesClientProvider
 */
@Restricted(NoExternalUse.class)
@Deprecated
public class KubernetesFactoryAdapter {

    private static final Logger LOGGER = Logger.getLogger(KubernetesFactoryAdapter.class.getName());

    private static final int DEFAULT_CONNECT_TIMEOUT = 5;
    private static final int DEFAULT_READ_TIMEOUT = 15;

    /**
     * How long a token obtained from the credential is reused before asking the credential again. Rotated service
     * account tokens are replaced well before the old one expires, so a short cache is safe and avoids resolving the
     * token (which may involve a remote call, e.g. Google OAuth) on every request.
     */
    static long TOKEN_CACHE_MILLIS = SystemProperties.getLong(
            KubernetesFactoryAdapter.class.getName() + ".tokenCacheMillis", TimeUnit.MINUTES.toMillis(1));

    private final String serviceAddress;
    private final String namespace;

    @CheckForNull
    private final String caCertData;

    @CheckForNull
    private final KubernetesAuth auth;

    private final boolean skipTlsVerify;
    private final int connectTimeout;
    private final int readTimeout;
    private final int maxRequestsPerHost;
    private final boolean useJenkinsProxy;

    public KubernetesFactoryAdapter(
            String serviceAddress,
            @CheckForNull String caCertData,
            @CheckForNull String credentials,
            boolean skipTlsVerify)
            throws KubernetesAuthException {
        this(serviceAddress, null, caCertData, credentials, skipTlsVerify);
    }

    public KubernetesFactoryAdapter(
            String serviceAddress,
            String namespace,
            @CheckForNull String caCertData,
            @CheckForNull String credentials,
            boolean skipTlsVerify)
            throws KubernetesAuthException {
        this(
                serviceAddress,
                namespace,
                caCertData,
                credentials,
                skipTlsVerify,
                DEFAULT_CONNECT_TIMEOUT,
                DEFAULT_READ_TIMEOUT);
    }

    public KubernetesFactoryAdapter(
            String serviceAddress,
            String namespace,
            @CheckForNull String caCertData,
            @CheckForNull String credentials,
            boolean skipTlsVerify,
            int connectTimeout,
            int readTimeout)
            throws KubernetesAuthException {
        this(
                serviceAddress,
                namespace,
                caCertData,
                credentials,
                skipTlsVerify,
                connectTimeout,
                readTimeout,
                KubernetesCloud.DEFAULT_MAX_REQUESTS_PER_HOST,
                false);
    }

    public KubernetesFactoryAdapter(
            String serviceAddress,
            String namespace,
            @CheckForNull String caCertData,
            @CheckForNull String credentialsId,
            boolean skipTlsVerify,
            int connectTimeout,
            int readTimeout,
            int maxRequestsPerHost,
            boolean useJenkinsProxy)
            throws KubernetesAuthException {
        this(
                serviceAddress,
                namespace,
                caCertData,
                credentialsId,
                Jenkins.get(),
                skipTlsVerify,
                connectTimeout,
                readTimeout,
                maxRequestsPerHost,
                useJenkinsProxy);
    }

    public KubernetesFactoryAdapter(
            String serviceAddress,
            String namespace,
            @CheckForNull String caCertData,
            @CheckForNull String credentialsId,
            @NonNull ItemGroup context,
            boolean skipTlsVerify,
            int connectTimeout,
            int readTimeout,
            int maxRequestsPerHost,
            boolean useJenkinsProxy)
            throws KubernetesAuthException {
        this.serviceAddress = serviceAddress;
        this.namespace = namespace;
        this.caCertData = decodeBase64IfNeeded(caCertData);
        this.auth = AuthenticationTokens.convert(KubernetesAuth.class, resolveCredentials(credentialsId, context));
        this.skipTlsVerify = skipTlsVerify;
        this.connectTimeout = connectTimeout;
        this.readTimeout = readTimeout;
        this.maxRequestsPerHost = maxRequestsPerHost;
        this.useJenkinsProxy = useJenkinsProxy;
    }

    private static String decodeBase64IfNeeded(String caCertData) {
        if (Util.fixEmpty(caCertData) != null) {
            try {
                // Decode Base64 if needed
                byte[] decode = Base64.getDecoder().decode(caCertData.getBytes(UTF_8));
                return new String(decode, UTF_8);
            } catch (IllegalArgumentException e) {
                return caCertData;
            }
        }
        return caCertData;
    }

    public KubernetesClient createClient() throws KubernetesAuthException {

        ConfigBuilder builder;

        if (StringUtils.isBlank(serviceAddress)) {
            LOGGER.log(FINE, "Autoconfiguring Kubernetes client");
            builder = new ConfigBuilder(Config.autoConfigure(null));
        } else {
            // Using Config.empty() disables autoconfiguration when both serviceAddress and auth are set
            builder = auth == null ? new ConfigBuilder(Config.autoConfigure(null)) : new ConfigBuilder(Config.empty());
            builder = builder.withMasterUrl(serviceAddress);
        }

        if (auth != null) {
            KubernetesAuthConfig authConfig =
                    new KubernetesAuthConfig(builder.getMasterUrl(), caCertData, skipTlsVerify);
            builder = auth.decorate(builder, authConfig);
            // If authentication is provided, disable autoconfigure flag to deactivate auto refresh
            builder = builder.withAutoConfigure(false);
            if (auth instanceof KubernetesAuthToken tokenAuth) {
                // A static oauthToken is never refreshed by the client, so long-lived clients (e.g. the Reaper pod
                // watch) would keep using an expired token after the kubelet rotates the service account token.
                // Resolve the token from the credential instead, cached for a short time.
                AtomicReference<String> lastToken = new AtomicReference<>(builder.getOauthToken());
                Supplier<String> token = Suppliers.memoizeWithExpiration(
                        () -> resolveToken(tokenAuth, authConfig, lastToken),
                        TOKEN_CACHE_MILLIS,
                        TimeUnit.MILLISECONDS);
                builder.withOauthToken(null).withOauthTokenProvider(token::get);
            }
        }

        if (skipTlsVerify) {
            builder.withTrustCerts(true);
        }

        if (caCertData != null) {
            // JENKINS-38829 CaCertData expects a Base64 encoded certificate
            builder.withCaCertData(Base64.getEncoder().encodeToString(caCertData.getBytes(UTF_8)));
        }

        builder = builder.withRequestTimeout(readTimeout * 1000).withConnectionTimeout(connectTimeout * 1000);
        builder.withMaxConcurrentRequestsPerHost(maxRequestsPerHost);
        builder.withMaxConcurrentRequests(maxRequestsPerHost);

        if (!StringUtils.isBlank(namespace)) {
            builder.withNamespace(namespace);
        } else if (StringUtils.isBlank(builder.getNamespace())) {
            builder.withNamespace("default");
        }

        LOGGER.log(FINE, "Creating Kubernetes client: {0}", this.toString());
        // JENKINS-63584 If Jenkins has a configured Proxy and cloud has enabled proxy usage pass the arguments to K8S
        LOGGER.log(FINE, "Proxy Settings for Cloud: " + useJenkinsProxy);
        if (useJenkinsProxy) {
            Jenkins jenkins = Jenkins.getInstanceOrNull();
            LOGGER.log(FINE, "Jenkins Instance: " + jenkins);
            if (jenkins != null) {
                ProxyConfiguration p = jenkins.proxy;
                LOGGER.log(FINE, "Proxy Instance: " + p);
                if (p != null) {
                    builder.withHttpsProxy("http://" + p.name + ":" + p.port);
                    builder.withHttpProxy("http://" + p.name + ":" + p.port);
                    String proxyUserName = p.getUserName();
                    if (proxyUserName != null) {
                        String password = getProxyPasswordDecrypted(p);
                        builder.withProxyUsername(proxyUserName);
                        builder.withProxyPassword(password);
                    }
                    builder.withNoProxy(getNoProxyHosts(p));
                }
            }
        }
        return new KubernetesClientBuilder().withConfig(builder.build()).build();
    }

    private static String resolveToken(
            KubernetesAuth auth, KubernetesAuthConfig authConfig, AtomicReference<String> lastToken) {
        try {
            String token =
                    auth.decorate(new ConfigBuilder(Config.empty()), authConfig).getOauthToken();
            if (StringUtils.isNotBlank(token)) {
                lastToken.set(token);
                return token;
            }
            LOGGER.log(WARNING, "Kubernetes credential returned an empty token, using the previous one");
        } catch (KubernetesAuthException | RuntimeException e) {
            // e.g. Google credentials throw a NullPointerException when the token endpoint is unavailable
            LOGGER.log(WARNING, "Failed to refresh Kubernetes token, using the previous one", e);
        }
        return lastToken.get();
    }

    /**
     * Get the no proxy hosts in the format supported by the Kubernetes Client implementation. In particular
     * <code>*</code> are not supported.
     *
     * For Example:
     * * <code>example.com</code> to not use the proxy for <code>example.com</code> and its subdomain.
     * * <code>.example.com</code> to not use the proxy for subdomains of <code>example.com</code>. But use it
     * for <code>.example.com</code>.
     *
     * Note: Jenkins Proxy supports wildcard such as <code>192.168.*</code> or <code>*my*.example.com</code> that cannot
     * be converted to the current kubernetes client implementation.
     *
     * @see https://github.com/fabric8io/kubernetes-client/blob/master/CHANGELOG.md#610-2022-08-31
     * @see https://www.gnu.org/software/wget/manual/html_node/Proxies.html.
     * @param proxy a {@link ProxyConfiguration}
     * @return the array of no proxy hosts
     */
    private String[] getNoProxyHosts(@NonNull ProxyConfiguration proxy) {
        Set<String> noProxyHosts = new HashSet<>();
        for (String noProxyHost : proxy.getNoProxyHost().split("\n")) {
            noProxyHosts.add(noProxyHost.replace("*", ""));
        }
        return noProxyHosts.toArray(new String[0]);
    }

    private String getProxyPasswordDecrypted(ProxyConfiguration p) {
        String passwordEncrypted = p.getPassword();
        String password = null;
        if (passwordEncrypted != null) {
            Secret secret = Secret.fromString(passwordEncrypted);
            password = Secret.toString(secret);
        }
        return password;
    }

    @Override
    public String toString() {
        return "KubernetesFactoryAdapter [serviceAddress=" + serviceAddress + ", namespace=" + namespace
                + ", caCertData=" + caCertData + ", credentials=" + auth + ", skipTlsVerify=" + skipTlsVerify
                + ", connectTimeout=" + connectTimeout + ", readTimeout=" + readTimeout + "]";
    }

    @CheckForNull
    private static StandardCredentials resolveCredentials(@CheckForNull String credentialsId, @NonNull ItemGroup owner)
            throws KubernetesAuthException {
        if (credentialsId == null) {
            return null;
        }

        StandardCredentials c = CredentialsMatchers.firstOrNull(
                CredentialsProvider.lookupCredentialsInItemGroup(
                        StandardCredentials.class, owner, ACL.SYSTEM2, Collections.emptyList()),
                CredentialsMatchers.allOf(
                        AuthenticationTokens.matcher(KubernetesAuth.class), CredentialsMatchers.withId(credentialsId)));

        if (c == null) {
            throw new KubernetesAuthException("No credentials found with id " + credentialsId);
        }
        return c;
    }
}
