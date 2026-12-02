/*
 * The MIT License
 *
 * Copyright (c) 2017, Carlos Sanchez
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */

package org.csanchez.jenkins.plugins.kubernetes;

import static io.fabric8.kubernetes.client.Config.KUBERNETES_HTTPS_PROXY;
import static io.fabric8.kubernetes.client.Config.KUBERNETES_HTTP_PROXY;
import static io.fabric8.kubernetes.client.Config.KUBERNETES_KUBECONFIG_FILE;
import static io.fabric8.kubernetes.client.Config.KUBERNETES_NAMESPACE_FILE;
import static io.fabric8.kubernetes.client.Config.KUBERNETES_NO_PROXY;
import static io.fabric8.kubernetes.client.Config.KUBERNETES_PROXY_PASSWORD;
import static io.fabric8.kubernetes.client.Config.KUBERNETES_PROXY_USERNAME;
import static io.fabric8.kubernetes.client.Config.KUBERNETES_SERVICE_HOST_PROPERTY;
import static io.fabric8.kubernetes.client.Config.KUBERNETES_SERVICE_PORT_PROPERTY;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.SystemCredentialsProvider;
import com.cloudbees.plugins.credentials.impl.BaseStandardCredentials;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.ProxyConfiguration;
import hudson.util.Secret;
import io.fabric8.kubernetes.api.model.PodListBuilder;
import io.fabric8.kubernetes.client.Config;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.server.mock.KubernetesMockServer;
import io.fabric8.mockwebserver.http.RecordedRequest;
import java.net.InetAddress;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.jenkinsci.plugins.kubernetes.auth.KubernetesAuthException;
import org.jenkinsci.plugins.plaincredentials.StringCredentials;
import org.jenkinsci.plugins.plaincredentials.impl.StringCredentialsImpl;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;

/**
 * Test the creation of clients
 */
public class KubernetesFactoryAdapterTest {

    private static final String[] SYSTEM_PROPERTY_NAMES = new String[] { //
        KUBERNETES_KUBECONFIG_FILE, //
        KUBERNETES_NAMESPACE_FILE, //
        KUBERNETES_HTTP_PROXY, //
        KUBERNETES_HTTPS_PROXY, //
        KUBERNETES_NO_PROXY, //
        KUBERNETES_PROXY_USERNAME, //
        KUBERNETES_PROXY_PASSWORD //
    };

    private static final String HTTP_PROXY = "http://example.com:123";
    private static final String HTTPS_PROXY = "https://example.com:123";
    private static final String NO_PROXY = "noproxy";
    private static final String PROXY_USERNAME = "proxy_username";
    private static final String PROXY_PASSWORD = "proxy_password";
    private static final String KUBERNETES_HOST = "kubernetes.example";
    private static final String KUBERNETES_PORT = "443";
    private static final String KUBERNETES_MASTER_URL = "https://" + KUBERNETES_HOST + ":" + KUBERNETES_PORT + "/";

    private Map<String, String> systemProperties = new HashMap<>();

    @Rule
    public JenkinsRule j = new JenkinsRule();

    @Before
    public void saveSystemProperties() {
        for (String key : SYSTEM_PROPERTY_NAMES) {
            systemProperties.put(key, System.getProperty(key));
            // use bogus values to avoid influence from environment
            System.setProperty(key, "src/test/resources/void");
        }

        // proxy system properties
        System.setProperty(KUBERNETES_HTTP_PROXY, HTTP_PROXY);
        System.setProperty(KUBERNETES_HTTPS_PROXY, HTTPS_PROXY);
        System.setProperty(KUBERNETES_NO_PROXY, NO_PROXY);
        System.setProperty(KUBERNETES_PROXY_USERNAME, PROXY_USERNAME);
        System.setProperty(KUBERNETES_PROXY_PASSWORD, PROXY_PASSWORD);
        System.setProperty(KUBERNETES_SERVICE_HOST_PROPERTY, KUBERNETES_HOST);
        System.setProperty(KUBERNETES_SERVICE_PORT_PROPERTY, KUBERNETES_PORT);
    }

    @After
    public void restoreSystemProperties() {
        KubernetesFactoryAdapter.TOKEN_CACHE_MILLIS = TimeUnit.MINUTES.toMillis(1);
        for (String key : systemProperties.keySet()) {
            String s = systemProperties.get(key);
            if (s != null) {
                System.setProperty(key, systemProperties.get(key));
            } else {
                System.clearProperty(key);
            }
        }
    }

    @Test
    public void defaultNamespace() throws Exception {
        KubernetesFactoryAdapter factory = new KubernetesFactoryAdapter(null, null, null, false);
        KubernetesClient client = factory.createClient();
        assertEquals("default", client.getNamespace());
        assertEquals(KUBERNETES_MASTER_URL, client.getConfiguration().getMasterUrl());
        assertTrue(client.getConfiguration().getAutoConfigure());
    }

    @Test
    public void autoConfig() throws Exception {
        System.setProperty(KUBERNETES_NAMESPACE_FILE, "src/test/resources/kubenamespace");
        KubernetesFactoryAdapter factory = new KubernetesFactoryAdapter(null, null, null, false);
        KubernetesClient client = factory.createClient();
        assertEquals("test-namespace", client.getNamespace());
        assertEquals(HTTP_PROXY, client.getConfiguration().getHttpProxy());
        assertEquals(HTTPS_PROXY, client.getConfiguration().getHttpsProxy());
        assertArrayEquals(new String[] {NO_PROXY}, client.getConfiguration().getNoProxy());
        assertEquals(PROXY_USERNAME, client.getConfiguration().getProxyUsername());
        assertEquals(PROXY_PASSWORD, client.getConfiguration().getProxyPassword());
        assertEquals(KUBERNETES_MASTER_URL, client.getConfiguration().getMasterUrl());
        assertTrue(client.getConfiguration().getAutoConfigure());
    }

    @Test
    public void autoConfigWithMasterUrl() throws Exception {
        KubernetesFactoryAdapter factory = new KubernetesFactoryAdapter("http://example.com", null, null, false);
        KubernetesClient client = factory.createClient();
        assertEquals(HTTP_PROXY, client.getConfiguration().getHttpProxy());
        assertEquals(HTTPS_PROXY, client.getConfiguration().getHttpsProxy());
        assertArrayEquals(new String[] {NO_PROXY}, client.getConfiguration().getNoProxy());
        assertEquals(PROXY_USERNAME, client.getConfiguration().getProxyUsername());
        assertEquals(PROXY_PASSWORD, client.getConfiguration().getProxyPassword());
        assertTrue(client.getConfiguration().getAutoConfigure());
        assertEquals("http://example.com/", client.getConfiguration().getMasterUrl());
    }

    @Test
    public void autoConfigWithMasterUrlWithoutAuth() throws Exception {
        System.setProperty(KUBERNETES_NAMESPACE_FILE, "src/test/resources/kubenamespace");
        KubernetesFactoryAdapter factory = new KubernetesFactoryAdapter("http://example.com", null, null, false);
        KubernetesClient client = factory.createClient();
        assertEquals("test-namespace", client.getNamespace());
        assertEquals(HTTP_PROXY, client.getConfiguration().getHttpProxy());
        assertEquals(HTTPS_PROXY, client.getConfiguration().getHttpsProxy());
        assertArrayEquals(new String[] {NO_PROXY}, client.getConfiguration().getNoProxy());
        assertEquals(PROXY_USERNAME, client.getConfiguration().getProxyUsername());
        assertEquals(PROXY_PASSWORD, client.getConfiguration().getProxyPassword());
        assertTrue(client.getConfiguration().getAutoConfigure());
        assertEquals("http://example.com/", client.getConfiguration().getMasterUrl());
    }

    @Test
    public void autoConfigWithKubeconfig() throws Exception {
        System.setProperty(KUBERNETES_KUBECONFIG_FILE, "src/test/resources/kubeconfig");
        KubernetesFactoryAdapter factory = new KubernetesFactoryAdapter("http://example.com", null, null, false);
        KubernetesClient client = factory.createClient();
        assertEquals("test-namespace", client.getNamespace());
        assertEquals(HTTP_PROXY, client.getConfiguration().getHttpProxy());
        assertEquals(HTTPS_PROXY, client.getConfiguration().getHttpsProxy());
        assertArrayEquals(new String[] {NO_PROXY}, client.getConfiguration().getNoProxy());
        assertEquals(PROXY_USERNAME, client.getConfiguration().getProxyUsername());
        assertEquals(PROXY_PASSWORD, client.getConfiguration().getProxyPassword());
        assertTrue(client.getConfiguration().getAutoConfigure());
        assertEquals("http://example.com/", client.getConfiguration().getMasterUrl());
    }

    @Test
    @Issue("JENKINS-70416")
    public void autoConfigWithAuth() throws Exception {
        System.setProperty(KUBERNETES_NAMESPACE_FILE, "src/test/resources/kubenamespace");
        StringCredentialsImpl tokenCredential = new StringCredentialsImpl(
                CredentialsScope.GLOBAL, "sa-token", "some credentials", Secret.fromString("sa-token"));
        SystemCredentialsProvider.getInstance().getCredentials().add(tokenCredential);
        KubernetesFactoryAdapter factory = new KubernetesFactoryAdapter(null, null, "sa-token", false);
        KubernetesClient client = factory.createClient();
        assertEquals("test-namespace", client.getNamespace());
        assertEquals(HTTP_PROXY, client.getConfiguration().getHttpProxy());
        assertEquals(HTTPS_PROXY, client.getConfiguration().getHttpsProxy());
        assertArrayEquals(new String[] {NO_PROXY}, client.getConfiguration().getNoProxy());
        assertEquals(PROXY_USERNAME, client.getConfiguration().getProxyUsername());
        assertEquals(PROXY_PASSWORD, client.getConfiguration().getProxyPassword());
        assertFalse(client.getConfiguration().getAutoConfigure());
        assertEquals(KUBERNETES_MASTER_URL, client.getConfiguration().getMasterUrl());
        assertEquals(
                "sa-token", client.getConfiguration().getOauthTokenProvider().getToken());
    }

    /**
     * Service account tokens mounted in the Jenkins pod are rotated by the kubelet. A long-lived client (e.g. the
     * one used by the Reaper pod watch) must pick up the rotated token instead of keeping the one read at creation,
     * otherwise requests and watch reconnects fail with 401 once the original token expires.
     */
    @Test
    public void tokenIsReloadedFromCredentialAfterRotation() throws Exception {
        KubernetesFactoryAdapter.TOKEN_CACHE_MILLIS = 1;
        assertEquals(List.of("Bearer old-token", "Bearer new-token"), authorizationHeadersAround("new-token"));
    }

    /** Tokens are cached so credentials doing remote calls (e.g. Google OAuth) are not hit on every request. */
    @Test
    public void tokenIsCachedBetweenRequests() throws Exception {
        assertEquals(List.of("Bearer old-token", "Bearer old-token"), authorizationHeadersAround("new-token"));
    }

    @Test
    public void emptyTokenFallsBackToPreviousToken() throws Exception {
        KubernetesFactoryAdapter.TOKEN_CACHE_MILLIS = 1;
        assertEquals(List.of("Bearer old-token", "Bearer old-token"), authorizationHeadersAround(""));
    }

    /** E.g. Google credentials throw a NullPointerException when the token endpoint is unavailable. */
    @Test
    public void credentialRuntimeFailureFallsBackToPreviousToken() throws Exception {
        KubernetesFactoryAdapter.TOKEN_CACHE_MILLIS = 1;
        assertEquals(List.of("Bearer old-token", "Bearer old-token"), authorizationHeadersAround(null));
    }

    /**
     * Makes two requests with a client authenticated by a credential holding {@code old-token}, changing the
     * credential's token to {@code rotatedToken} in between ({@code null} makes the credential throw), and returns the Authorization header of each request.
     */
    private List<String> authorizationHeadersAround(String rotatedToken) throws Exception {
        KubernetesMockServer server = new KubernetesMockServer();
        server.init(InetAddress.getLoopbackAddress(), 0);
        try {
            server.expect()
                    .get()
                    .withPath("/api/v1/namespaces/default/pods")
                    .andReturn(200, new PodListBuilder().build())
                    .always();
            RotatingTokenCredentials credentials = new RotatingTokenCredentials("rotating-token", "old-token");
            SystemCredentialsProvider.getInstance().getCredentials().add(credentials);

            KubernetesFactoryAdapter factory = new KubernetesFactoryAdapter(
                    server.url("/"), "default", null, "rotating-token", true, 15, 5, 32, false);
            try (KubernetesClient client = factory.createClient()) {
                client.pods().list();
                credentials.token = rotatedToken;
                Thread.sleep(10); // let a 1ms token cache expire
                client.pods().list();
            }

            RecordedRequest first = server.takeRequest();
            RecordedRequest second = server.takeRequest();
            return List.of(first.getHeader("Authorization"), second.getHeader("Authorization"));
        } finally {
            server.destroy();
        }
    }

    /** String credentials whose secret can change, like the file backed "Kubernetes Service Account" credential. */
    private static class RotatingTokenCredentials extends BaseStandardCredentials implements StringCredentials {
        private volatile String token;

        RotatingTokenCredentials(String id, String token) {
            super(CredentialsScope.GLOBAL, id, null);
            this.token = token;
        }

        @NonNull
        @Override
        public Secret getSecret() {
            if (token == null) {
                throw new IllegalStateException("token unavailable");
            }
            return Secret.fromString(token);
        }
    }

    @Test
    @Issue("JENKINS-70563")
    public void jenkinsProxyConfiguration() throws KubernetesAuthException {

        j.jenkins.setProxy(new ProxyConfiguration(
                "proxy.com", 123, PROXY_USERNAME, PROXY_PASSWORD, "*acme.com\n*acme*.com\n*.example.com|192.168.*"));
        KubernetesFactoryAdapter factory =
                new KubernetesFactoryAdapter("http://acme.com", null, null, null, false, 15, 5, 32, true);
        try (KubernetesClient client = factory.createClient()) {
            Config configuration = client.getConfiguration();
            assertEquals("http://proxy.com:123", configuration.getHttpProxy());
            assertEquals(PROXY_USERNAME, configuration.getProxyUsername());
            assertEquals(PROXY_PASSWORD, configuration.getProxyPassword());
            assertArrayEquals(new String[] {"acme.com", ".example.com|192.168."}, configuration.getNoProxy());
            assertEquals("http://proxy.com:123", configuration.getHttpsProxy());
        }

        j.jenkins.setProxy(new ProxyConfiguration("proxy.com", 123, PROXY_USERNAME, PROXY_PASSWORD, "*acme.com"));
        factory = new KubernetesFactoryAdapter("http://acme.com", null, null, null, false, 15, 5, 32, true);
        try (KubernetesClient client = factory.createClient()) {
            Config configuration = client.getConfiguration();
            assertEquals("http://proxy.com:123", configuration.getHttpProxy());
            assertEquals(PROXY_USERNAME, configuration.getProxyUsername());
            assertEquals(PROXY_PASSWORD, configuration.getProxyPassword());
            assertArrayEquals(new String[] {"acme.com"}, configuration.getNoProxy());
            assertEquals("http://proxy.com:123", configuration.getHttpsProxy());
        }
        factory = new KubernetesFactoryAdapter("http://k8s.acme.com", null, null, null, false, 15, 5, 32, true);
        try (KubernetesClient client = factory.createClient()) {
            Config configuration = client.getConfiguration();
            assertEquals("http://proxy.com:123", configuration.getHttpProxy());
            assertEquals(PROXY_USERNAME, configuration.getProxyUsername());
            assertEquals(PROXY_PASSWORD, configuration.getProxyPassword());
            assertArrayEquals(new String[] {"acme.com"}, configuration.getNoProxy());
            assertEquals("http://proxy.com:123", configuration.getHttpsProxy());
        }

        j.jenkins.setProxy(new ProxyConfiguration("proxy.com", 123, PROXY_USERNAME, PROXY_PASSWORD, "*.acme.com"));
        factory = new KubernetesFactoryAdapter("http://acme.com", null, null, null, false, 15, 5, 32, true);
        try (KubernetesClient client = factory.createClient()) {
            Config configuration = client.getConfiguration();
            assertEquals("http://proxy.com:123", configuration.getHttpProxy());
            assertEquals(PROXY_USERNAME, configuration.getProxyUsername());
            assertEquals(PROXY_PASSWORD, configuration.getProxyPassword());
            assertArrayEquals(new String[] {".acme.com"}, configuration.getNoProxy());
            assertEquals("http://proxy.com:123", configuration.getHttpsProxy());
        }
        factory = new KubernetesFactoryAdapter("http://k8s.acme.com", null, null, null, false, 15, 5, 32, true);
        try (KubernetesClient client = factory.createClient()) {
            Config configuration = client.getConfiguration();
            assertEquals("http://proxy.com:123", configuration.getHttpProxy());
            assertEquals(PROXY_USERNAME, configuration.getProxyUsername());
            assertEquals(PROXY_PASSWORD, configuration.getProxyPassword());
            assertArrayEquals(new String[] {".acme.com"}, configuration.getNoProxy());
            assertEquals("http://proxy.com:123", configuration.getHttpsProxy());
        }
    }
}
