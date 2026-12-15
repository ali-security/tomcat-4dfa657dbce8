/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.tomcat.util.net;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

import org.apache.catalina.Context;
import org.apache.catalina.LifecycleException;
import org.apache.catalina.LifecycleState;
import org.apache.catalina.connector.Connector;
import org.apache.catalina.startup.TesterServlet;
import org.apache.catalina.startup.Tomcat;
import org.apache.catalina.startup.TomcatBaseTest;
import org.apache.tomcat.util.net.SSLHostConfigCertificate.Type;

/*
 * A configured CRL that can't be loaded must prevent the TLS configuration from being used, whichever TLS
 * implementation is used. If the error were only logged, the connector would start and client certificates would be
 * accepted without being checked against the CRL.
 */
@RunWith(Parameterized.class)
public class TestSSLHostConfigInvalidCrl extends TomcatBaseTest {

    /*
     * Valid PEM framing (so it is recognised as a CRL) but the content is not a DER encoded CRL.
     */
    private static final String INVALID_CRL =
            "-----BEGIN X509 CRL-----\n" + "Tm90IGEgdmFsaWQgQ1JM\n" + "-----END X509 CRL-----\n";

    @Parameters(name = "{0}, valid CRL {3}")
    public static Collection<Object[]> parameters() {
        List<Object[]> parameterSets = new ArrayList<>();
        for (Boolean crlIsValid : booleans) {
            parameterSets.add(new Object[] { "JSSE", Boolean.FALSE,
                    "org.apache.tomcat.util.net.jsse.JSSEImplementation", crlIsValid });
            parameterSets.add(new Object[] { "OpenSSL-FFM", Boolean.TRUE,
                    "org.apache.tomcat.util.net.openssl.panama.OpenSSLImplementation", crlIsValid });
        }

        return parameterSets;
    }

    @Parameter(0)
    public String connectorName;

    @Parameter(1)
    public boolean useOpenSSL;

    @Parameter(2)
    public String sslImplementationName;

    @Parameter(3)
    public boolean crlIsValid;


    @Test
    public void testConnectorStart() throws Exception {
        Tomcat tomcat = getTomcatInstance();
        Connector connector = tomcat.getConnector();
        connector.setPort(0);
        connector.setScheme("https");
        connector.setSecure(true);
        Assert.assertTrue(connector.setProperty("SSLEnabled", "true"));

        SSLHostConfig sslHostConfig = new SSLHostConfig();
        // Use PEM files for the server certificate so the OpenSSL implementation loads the CRL itself
        SSLHostConfigCertificate certificate = new SSLHostConfigCertificate(sslHostConfig, Type.RSA);
        certificate.setCertificateFile(new File(TesterSupport.LOCALHOST_RSA_CERT_PEM).getAbsolutePath());
        certificate.setCertificateKeyFile(new File(TesterSupport.LOCALHOST_RSA_KEY_PEM).getAbsolutePath());
        sslHostConfig.addCertificate(certificate);
        if (useOpenSSL) {
            sslHostConfig.setCaCertificateFile(new File(TesterSupport.CA_CERT_PEM).getAbsolutePath());
        } else {
            sslHostConfig.setTruststoreFile(new File(TesterSupport.CA_JKS).getAbsolutePath());
        }

        if (crlIsValid) {
            sslHostConfig.setCertificateRevocationListFile(new File(TesterSupport.EMPTY_CRL).getAbsolutePath());
        } else {
            File invalidCrl = new File(getTemporaryDirectory(), "invalid-crl-" + System.nanoTime() + ".pem");
            Files.write(invalidCrl.toPath(), INVALID_CRL.getBytes(StandardCharsets.US_ASCII));
            addDeleteOnTearDown(invalidCrl);
            sslHostConfig.setCertificateRevocationListFile(invalidCrl.getAbsolutePath());
        }
        connector.addSslHostConfig(sslHostConfig);

        TesterSupport.configureSSLImplementation(tomcat, sslImplementationName, useOpenSSL);

        // Simple webapp
        Context ctxt = getProgrammaticRootContext();
        Tomcat.addServlet(ctxt, "TesterServlet", new TesterServlet());
        ctxt.addServletMappingDecoded("/*", "TesterServlet");

        try {
            tomcat.start();
        } catch (LifecycleException e) {
            // Depending on configuration, a connector that fails to initialise may also fail the start
            if (crlIsValid) {
                throw e;
            }
        }

        if (crlIsValid) {
            // Control. The configuration is otherwise valid.
            Assert.assertEquals(LifecycleState.STARTED, connector.getState());
        } else {
            Assert.assertEquals("The connector must not start if the CRL could not be loaded", LifecycleState.FAILED,
                    connector.getState());
        }
    }
}
