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

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.artifact.DefaultArtifact;
import org.apache.maven.artifact.handler.DefaultArtifactHandler;
import org.apache.maven.model.Build;
import org.apache.maven.model.Extension;
import org.apache.maven.model.Model;
import org.apache.maven.model.ReportPlugin;
import org.apache.maven.model.Reporting;
import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProjectArtifactsTest {

    private static Artifact artifact(String artifactId, String... trail) {
        Artifact artifact =
                new DefaultArtifact("groupId", artifactId, "1.0", "compile", "jar", null, new DefaultArtifactHandler());
        if (trail.length > 0) {
            artifact.setDependencyTrail(Arrays.asList(trail));
        }
        return artifact;
    }

    private static Set<String> artifactIds(Set<Artifact> artifacts) {
        return artifacts.stream().map(Artifact::getArtifactId).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    @Test
    void directDependenciesLeaveOutTransitiveOnes() {
        MavenProject project = new MavenProject();
        Set<Artifact> artifacts = new LinkedHashSet<>();
        artifacts.add(artifact("direct", "groupId:project:jar:1.0", "groupId:direct:jar:1.0"));
        artifacts.add(artifact(
                "transitive", "groupId:project:jar:1.0", "groupId:direct:jar:1.0", "groupId:transitive:jar:1.0"));
        artifacts.add(artifact("without-trail"));
        project.setArtifacts(artifacts);

        assertEquals(
                new LinkedHashSet<>(Arrays.asList("direct", "without-trail")),
                artifactIds(ProjectArtifacts.getDirectDependencyArtifacts(project)));
    }

    @Test
    void reportPluginArtifactsComeFromTheReportingSection() {
        ReportPlugin versioned = new ReportPlugin();
        versioned.setGroupId("groupId");
        versioned.setArtifactId("versioned-report");
        versioned.setVersion("1.0-SNAPSHOT");
        ReportPlugin unversioned = new ReportPlugin();
        unversioned.setGroupId("groupId");
        unversioned.setArtifactId("unversioned-report");
        Reporting reporting = new Reporting();
        reporting.addPlugin(versioned);
        reporting.addPlugin(unversioned);
        Model model = new Model();
        model.setReporting(reporting);
        MavenProject project = new MavenProject(model);

        Map<String, Artifact> artifacts = ProjectArtifacts.getReportPluginArtifactMap(project);

        assertEquals(2, artifacts.size());
        Artifact snapshot = artifacts.get("groupId:versioned-report");
        assertEquals("1.0-SNAPSHOT", snapshot.getVersion());
        assertEquals("maven-plugin", snapshot.getType());
        assertEquals("jar", snapshot.getArtifactHandler().getExtension());
        assertTrue(snapshot.getArtifactHandler().isAddedToClasspath());
        assertTrue(snapshot.isSnapshot());
        assertEquals("RELEASE", artifacts.get("groupId:unversioned-report").getVersion());
    }

    @Test
    void extensionArtifactsComeFromTheBuildSection() {
        Extension versioned = new Extension();
        versioned.setGroupId("groupId");
        versioned.setArtifactId("versioned-extension");
        versioned.setVersion("1.0-SNAPSHOT");
        Extension unversioned = new Extension();
        unversioned.setGroupId("groupId");
        unversioned.setArtifactId("unversioned-extension");
        Build build = new Build();
        build.addExtension(versioned);
        build.addExtension(unversioned);
        Model model = new Model();
        model.setBuild(build);
        MavenProject project = new MavenProject(model);

        Map<String, Artifact> artifacts = ProjectArtifacts.getExtensionArtifactMap(project);

        assertEquals(2, artifacts.size());
        Artifact snapshot = artifacts.get("groupId:versioned-extension");
        assertEquals("1.0-SNAPSHOT", snapshot.getVersion());
        assertEquals("jar", snapshot.getType());
        assertEquals("jar", snapshot.getArtifactHandler().getExtension());
        assertEquals("RELEASE", artifacts.get("groupId:unversioned-extension").getVersion());
    }

    @Test
    void aProjectWithoutReportingOrExtensionsHasNoArtifactsForThem() {
        MavenProject project = new MavenProject(new Model());

        assertTrue(ProjectArtifacts.getReportPluginArtifacts(project).isEmpty());
        assertTrue(ProjectArtifacts.getExtensionArtifacts(project).isEmpty());
        assertTrue(ProjectArtifacts.getDirectDependencyArtifacts(project).isEmpty());
    }
}
