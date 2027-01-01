/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.maven.plugins.release;

import javax.inject.Inject;

import java.io.File;

import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.scm.manager.ScmManager;
import org.apache.maven.shared.release.DefaultReleaseManagerListener;
import org.apache.maven.shared.release.ReleaseExecutionException;
import org.apache.maven.shared.release.ReleaseFailureException;
import org.apache.maven.shared.release.ReleaseManager;
import org.apache.maven.shared.release.ReleasePerformRequest;
import org.apache.maven.shared.release.config.ReleaseDescriptorBuilder;

/**
 * Perform a release from SCM, either from a specified tag, or the tag representing the previous release in
 * the working copy created by <code>release:prepare</code>.
 * For more info see <a href="https://maven.apache.org/plugins/maven-release-plugin/usage/perform-release.html"
 * >https://maven.apache.org/plugins/maven-release-plugin/usage/perform-release.html</a>.
 *
 * @author <a href="mailto:evenisse@apache.org">Emmanuel Venisse</a>
 * @author <a href="mailto:brett@apache.org">Brett Porter</a>
 */
@Mojo(name = "perform", aggregator = true, requiresProject = false)
public class PerformReleaseMojo extends AbstractScmReadReleaseMojo {
    /**
     * A space separated list of goals to execute on release perform. Default value is either <code>deploy</code> or
     * <code>deploy site-deploy</code>, if the project has a &lt;distributionManagement&gt;/&lt;site&gt; element.
     */
    @Parameter(property = "goals")
    String goals;

    /**
     * Comma separated profiles to enable on release perform, in addition to active profiles for project execution.
     *
     * @since 2.0-beta-8
     */
    @Parameter(property = "releaseProfiles")
    private String releaseProfiles;

    /**
     * The checkout directory.
     */
    @Parameter(defaultValue = "${project.build.directory}/checkout", property = "workingDirectory", required = true)
    private File workingDirectory;

    /**
     * The SCM URL to checkout from. If omitted, the one from the <code>release.properties</code> file is used, followed
     * by the URL from the current POM.
     */
    @Parameter(property = "connectionUrl")
    private String connectionUrl;

    /**
     * The SCM tag to checkout. Required for SCMs like Git, where the tag cannot be part of the
     * <code>connectionUrl</code>. A tag stored in the <code>release.properties</code> file takes precedence.
     *
     * @since 3.4.0
     */
    @Parameter(property = "tag")
    private String tag;

    /**
     * Use a local checkout instead of doing a checkout from the upstream repository.
     * ATTENTION: This will only work with distributed SCMs which support the file:// protocol
     * like e.g. git, jgit or hg!
     *
     * TODO: we should think about having the defaults for the various SCM providers provided via modello!
     *
     * @since 2.0 for release:perform and 2.5.2 for release:stage
     */
    @Parameter(defaultValue = "false", property = "localCheckout")
    private boolean localCheckout;

    /**
     * Whether to use the default {@code release-profile} from the Maven super POM,
     * which adds sources and javadocs to the released artifacts when appropriate.
     *
     * @deprecated The {@code release-profile} is being removed from future versions
     *             of the Maven super POM. Projects that require sources or javadocs
     *             to be attached during a release should configure their own
     *             explicit build or release profiles instead of relying on this
     *             implicit profile.
     */
    @Deprecated
    @Parameter(defaultValue = "false", property = "useReleaseProfile")
    private boolean useReleaseProfile;

    /**
     * Dry run: don't checkout anything from the scm repository, or modify the checkout.
     * The goals (by default at least {@code deploy}) will <strong>not</strong> be executed.
     */
    @Parameter(defaultValue = "false", property = "dryRun")
    private boolean dryRun;

    @Inject
    public PerformReleaseMojo(ReleaseManager releaseManager, ScmManager scmManager) {
        super(releaseManager, scmManager);
    }

    @Override
    protected String getAdditionalProfiles() {
        return releaseProfiles;
    }

    @Override
    public void execute() throws MojoExecutionException, MojoFailureException {
        super.execute();

        // goals may be split into multiple lines in configuration.
        // Let's build a single line command
        if (goals != null) {
            goals = String.join(" ", goals.split("\\s+"));
        }

        try {
            setDeploymentRepository();
            // Note that the working directory here is not the same as in the release configuration, so don't reuse that
            ReleaseDescriptorBuilder releaseDescriptor = createReleaseDescriptor();
            if (connectionUrl != null) {
                releaseDescriptor.setScmSourceUrl(connectionUrl);
            }
            if (tag != null) {
                releaseDescriptor.setScmReleaseLabel(tag);
            }

            releaseDescriptor.setLocalCheckout(localCheckout);

            releaseDescriptor.setCheckoutDirectory(getCheckoutDirectory().getAbsolutePath());
            releaseDescriptor.setUseReleaseProfile(useReleaseProfile);

            createGoals();
            releaseDescriptor.setPerformGoals(goals);

            ReleasePerformRequest performRequest = new ReleasePerformRequest();
            performRequest.setReleaseDescriptorBuilder(releaseDescriptor);
            performRequest.setReleaseEnvironment(getReleaseEnvironment());
            performRequest.setReactorProjects(getReactorProjects());
            performRequest.setReleaseManagerListener(new DefaultReleaseManagerListener(getLog(), dryRun));
            performRequest.setDryRun(dryRun);

            releaseManager.perform(performRequest);
        } catch (ReleaseExecutionException e) {
            throw new MojoExecutionException(e.getMessage(), e);
        } catch (ReleaseFailureException e) {
            throw new MojoFailureException(e.getMessage(), e);
        }
    }

    private File getCheckoutDirectory() {
        if (project.getBasedir() == null) {
            // without a POM, Maven uses a stub project whose build directory contains an unresolved ${project.basedir}
            File unresolvedDefault = new File(project.getBuild().getDirectory(), "checkout");
            if (workingDirectory.toPath().endsWith(unresolvedDefault.toPath())) {
                return new File(getBasedir(), "target/checkout");
            }
        }
        return workingDirectory;
    }

    /** Just here so it may be overridden by StageReleaseMojo. */
    void setDeploymentRepository() {}

    /** Just here so it may be overridden by StageReleaseMojo. */
    void createGoals() {
        if (goals == null) {
            // set default
            goals = "deploy";
            if (project.getDistributionManagement() != null
                    && project.getDistributionManagement().getSite() != null) {
                goals += " site-deploy";
            }
        }
    }
}
