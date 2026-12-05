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
package org.apache.maven.shared.release.phase;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.artifact.ArtifactUtils;
import org.apache.maven.artifact.DefaultArtifact;
import org.apache.maven.artifact.handler.ArtifactHandler;
import org.apache.maven.artifact.handler.DefaultArtifactHandler;
import org.apache.maven.artifact.versioning.InvalidVersionSpecificationException;
import org.apache.maven.artifact.versioning.VersionRange;
import org.apache.maven.model.Extension;
import org.apache.maven.model.ReportPlugin;
import org.apache.maven.model.Reporting;
import org.apache.maven.project.MavenProject;

/**
 * Reads the artifacts of a project's direct dependencies, report plugins and build extensions without the
 * {@link MavenProject} methods deprecated since Maven 3 ({@code getDependencyArtifacts()},
 * {@code getReportArtifacts()}, {@code getReportArtifactMap()}, {@code getExtensionArtifacts()} and
 * {@code getExtensionArtifactMap()}).
 */
final class ProjectArtifacts {
    private static final String RELEASE_VERSION = "RELEASE";

    private ProjectArtifacts() {
        // utility class
    }

    /**
     * The direct dependencies of the project: {@link MavenProject#getArtifacts()} narrowed to the artifacts whose
     * dependency trail is the project followed by the artifact itself. An artifact without a dependency trail is
     * kept, as nothing says it was reached through another dependency.
     *
     * @param project the project
     * @return the artifacts of the direct dependencies, never {@code null}
     */
    static Set<Artifact> getDirectDependencyArtifacts(MavenProject project) {
        Set<Artifact> directDependencies = new LinkedHashSet<>();
        for (Artifact artifact : project.getArtifacts()) {
            List<String> trail = artifact.getDependencyTrail();
            if (trail == null || trail.size() <= 2) {
                directDependencies.add(artifact);
            }
        }
        return directDependencies;
    }

    /**
     * The artifacts of the project's report plugins, read from the reporting section of its model, as Maven 3
     * builds them: a {@code maven-plugin} artifact at the declared version, or {@code RELEASE} without one. A
     * report plugin whose version is not a valid version specification is left out.
     *
     * @param project the project
     * @return the report plugin artifacts, never {@code null}
     */
    static Set<Artifact> getReportPluginArtifacts(MavenProject project) {
        Set<Artifact> reportArtifacts = new LinkedHashSet<>();
        Reporting reporting = project.getModel().getReporting();
        if (reporting == null) {
            return reportArtifacts;
        }
        for (ReportPlugin reportPlugin : reporting.getPlugins()) {
            String version = isEmpty(reportPlugin.getVersion()) ? RELEASE_VERSION : reportPlugin.getVersion();
            VersionRange versionRange;
            try {
                versionRange = VersionRange.createFromVersionSpec(version);
            } catch (InvalidVersionSpecificationException e) {
                continue;
            }
            reportArtifacts.add(createArtifact(
                    reportPlugin.getGroupId(),
                    reportPlugin.getArtifactId(),
                    versionRange,
                    Artifact.SCOPE_RUNTIME,
                    "maven-plugin"));
        }
        return reportArtifacts;
    }

    /**
     * The report plugin artifacts of {@link #getReportPluginArtifacts(MavenProject)}, by versionless id.
     *
     * @param project the project
     * @return the report plugin artifacts by {@code groupId:artifactId}, never {@code null}
     */
    static Map<String, Artifact> getReportPluginArtifactMap(MavenProject project) {
        return ArtifactUtils.artifactMapByVersionlessId(getReportPluginArtifacts(project));
    }

    /**
     * The artifacts of the project's build extensions, read from the build section of its model, as Maven 3 builds
     * them: a {@code jar} artifact at the declared version, or {@code RELEASE} without one.
     *
     * @param project the project
     * @return the build extension artifacts, never {@code null}
     */
    static Set<Artifact> getExtensionArtifacts(MavenProject project) {
        Set<Artifact> extensionArtifacts = new LinkedHashSet<>();
        List<Extension> extensions = project.getBuildExtensions();
        if (extensions != null) {
            for (Extension extension : extensions) {
                String version = isEmpty(extension.getVersion()) ? RELEASE_VERSION : extension.getVersion();
                extensionArtifacts.add(createArtifact(
                        extension.getGroupId(),
                        extension.getArtifactId(),
                        VersionRange.createFromVersion(version),
                        null,
                        "jar"));
            }
        }
        return extensionArtifacts;
    }

    /**
     * The build extension artifacts of {@link #getExtensionArtifacts(MavenProject)}, by versionless id.
     *
     * @param project the project
     * @return the build extension artifacts by {@code groupId:artifactId}, never {@code null}
     */
    static Map<String, Artifact> getExtensionArtifactMap(MavenProject project) {
        return ArtifactUtils.artifactMapByVersionlessId(getExtensionArtifacts(project));
    }

    private static Artifact createArtifact(
            String groupId, String artifactId, VersionRange versionRange, String scope, String type) {
        return new DefaultArtifact(groupId, artifactId, versionRange, scope, type, null, artifactHandler(type));
    }

    /**
     * An artifact handler for {@code type} with the settings of the handler Maven 3 registers for it: a
     * {@code maven-plugin} or {@code jar} artifact is a Java {@code jar} on the classpath.
     *
     * @param type the artifact type
     * @return the artifact handler, never {@code null}
     */
    static ArtifactHandler artifactHandler(String type) {
        DefaultArtifactHandler handler = new DefaultArtifactHandler(type);
        if ("maven-plugin".equals(type) || "jar".equals(type)) {
            handler.setExtension("jar");
            handler.setLanguage("java");
            handler.setAddedToClasspath(true);
        }
        return handler;
    }

    private static boolean isEmpty(String value) {
        return value == null || value.isEmpty();
    }
}
