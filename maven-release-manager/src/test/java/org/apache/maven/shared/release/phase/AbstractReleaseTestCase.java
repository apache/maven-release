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

import javax.inject.Inject;
import javax.xml.parsers.DocumentBuilderFactory;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.artifact.ArtifactUtils;
import org.apache.maven.artifact.DefaultArtifact;
import org.apache.maven.artifact.handler.manager.ArtifactHandlerManager;
import org.apache.maven.artifact.versioning.InvalidVersionSpecificationException;
import org.apache.maven.artifact.versioning.VersionRange;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Profile;
import org.apache.maven.model.Repository;
import org.apache.maven.project.DefaultProjectBuildingRequest;
import org.apache.maven.project.MavenProject;
import org.apache.maven.project.ProjectBuilder;
import org.apache.maven.project.ProjectBuildingRequest;
import org.apache.maven.project.ProjectBuildingRequest.RepositoryMerging;
import org.apache.maven.project.ProjectBuildingResult;
import org.apache.maven.project.ProjectSorter;
import org.apache.maven.scm.manager.ScmManager;
import org.apache.maven.shared.release.config.ReleaseDescriptorBuilder;
import org.apache.maven.shared.release.scm.ScmTranslator;
import org.apache.maven.shared.release.scm.SubversionScmTranslator;
import org.apache.maven.shared.release.stubs.ScmManagerStub;
import org.codehaus.plexus.PlexusContainer;
import org.codehaus.plexus.testing.PlexusTestConfiguration;
import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.internal.impl.SimpleLocalRepositoryManagerFactory;
import org.eclipse.aether.repository.LocalRepository;
import org.eclipse.aether.repository.WorkspaceReader;
import org.eclipse.aether.repository.WorkspaceRepository;
import org.eclipse.aether.util.repository.ChainedLocalRepositoryManager;
import org.junit.jupiter.api.BeforeEach;
import org.xmlunit.builder.DiffBuilder;
import org.xmlunit.diff.Comparison;
import org.xmlunit.diff.ComparisonResult;
import org.xmlunit.diff.ComparisonType;
import org.xmlunit.diff.DefaultNodeMatcher;
import org.xmlunit.diff.Diff;
import org.xmlunit.diff.DifferenceEvaluator;
import org.xmlunit.diff.ElementSelectors;
import org.xmlunit.util.DocumentBuilderFactoryConfigurer;

import static org.codehaus.plexus.testing.PlexusExtension.getBasedir;
import static org.codehaus.plexus.testing.PlexusExtension.getTestFile;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Base class for some release tests.
 *
 * @author <a href="mailto:brett@apache.org">Brett Porter</a>
 */
public abstract class AbstractReleaseTestCase implements PlexusTestConfiguration {
    private static final DocumentBuilderFactory DOCUMENT_BUILDER_FACTORY = DocumentBuilderFactoryConfigurer.builder()
            // .withDTDParsingDisabled()
            .build()
            .configure(DocumentBuilderFactory.newInstance());

    @Inject
    protected ProjectBuilder projectBuilder;

    protected File localRepository;

    @Inject
    private ArtifactHandlerManager artifactHandlerManager;

    protected ScmManagerStub scmManager;

    @Override
    public void customizeContainer(PlexusContainer container) {
        scmManager = new ScmManagerStub();
        container.addComponent(scmManager, ScmManager.class.getName());
        container.addComponent(new SubversionScmTranslator(), ScmTranslator.class, "stub-provider");
    }

    @BeforeEach
    void setupAbstractReleaseTestCase() throws Exception {
        localRepository = getTestFile("target/local-repository");
    }

    protected Path getWorkingDirectory(String workingDir) {
        return Paths.get(getBasedir(), "target/test-classes").resolve(Paths.get("projects", workingDir));
    }

    protected List<MavenProject> createReactorProjects(String path, String subpath) throws Exception {
        return createReactorProjects(path, path, subpath);
    }

    protected ReleaseDescriptorBuilder createReleaseDescriptorBuilder(List<MavenProject> reactorProjects) {
        ReleaseDescriptorBuilder builder = new ReleaseDescriptorBuilder();
        for (MavenProject project : reactorProjects) {
            builder.putOriginalVersion(project.getGroupId() + ':' + project.getArtifactId(), project.getVersion());
        }
        return builder;
    }

    /**
     *
     * @param sourcePath sourceDirectory to copy from
     * @param targetPath targetDirectory to copy to
     * @param executionRoot sub directory of targetPath in case the root pom.xml is not used (e.g. flat projects)
     * @return all Maven projects
     * @throws Exception if any occurs
     */
    protected List<MavenProject> createReactorProjects(String sourcePath, String targetPath, String executionRoot)
            throws Exception {
        final Path testCaseRootFrom =
                Paths.get(getBasedir(), "src/test/resources").resolve(Paths.get("projects", sourcePath));

        final Path testCaseRootTo = getWorkingDirectory(targetPath);

        // Recopy the test resources since they are modified in some tests
        Files.walkFileTree(testCaseRootFrom, new SimpleFileVisitor<Path>() {

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Path relPath = testCaseRootFrom.relativize(file);

                if (!relPath.toFile().getName().startsWith("expected-")) {
                    Files.createDirectories(testCaseRootTo.resolve(relPath).getParent());

                    Files.copy(file, testCaseRootTo.resolve(relPath), StandardCopyOption.REPLACE_EXISTING);
                }

                return FileVisitResult.CONTINUE;
            }
        });

        Path projectFile;
        if (executionRoot == null) {
            projectFile = testCaseRootTo.resolve("pom.xml");
        } else {
            projectFile = testCaseRootTo.resolve(Paths.get(executionRoot, "pom.xml"));
        }

        Repository repository = new Repository();
        repository.setId("central");
        repository.setUrl(getRemoteRepositoryURL());

        Profile profile = new Profile();
        profile.setId("profile");
        profile.addRepository(repository);

        ProjectBuildingRequest buildingRequest = new DefaultProjectBuildingRequest();
        buildingRequest.setRepositoryMerging(RepositoryMerging.REQUEST_DOMINANT);
        DefaultRepositorySystemSession repositorySession = new DefaultRepositorySystemSession();
        SimpleLocalRepositoryManagerFactory localRepositoryManagerFactory = new SimpleLocalRepositoryManagerFactory();
        // build extensions are resolved from the plugin repositories, which are those of the model: read them from
        // a copy of the test repository as well, after the local repository (the resolver may write beside the
        // snapshots it finds there)
        repositorySession.setLocalRepositoryManager(new ChainedLocalRepositoryManager(
                localRepositoryManagerFactory.newInstance(repositorySession, new LocalRepository(localRepository)),
                Collections.singletonList(localRepositoryManagerFactory.newInstance(
                        repositorySession, new LocalRepository(copyRemoteRepository()))),
                true));
        buildingRequest.setRepositorySession(repositorySession);
        buildingRequest.addProfile(profile);
        buildingRequest.setActiveProfileIds(Collections.singletonList(profile.getId()));
        buildingRequest.setResolveDependencies(true);

        List<ProjectBuildingResult> buildingResults =
                projectBuilder.build(Collections.singletonList(projectFile.toFile()), true, buildingRequest);

        List<MavenProject> reactorProjects = new ArrayList<>();
        for (ProjectBuildingResult buildingResult : buildingResults) {
            reactorProjects.add(buildingResult.getProject());
        }

        WorkspaceReader simpleReactorReader = new SimpleReactorWorkspaceReader(reactorProjects);
        repositorySession.setWorkspaceReader(simpleReactorReader);

        ProjectSorter sorter = new ProjectSorter(reactorProjects);
        reactorProjects = sorter.getSortedProjects();

        List<MavenProject> resolvedProjects = new ArrayList<>(reactorProjects.size());
        for (MavenProject project : reactorProjects) {
            MavenProject resolvedProject =
                    projectBuilder.build(project.getFile(), buildingRequest).getProject();

            // from LifecycleDependencyResolver: the artifacts of the direct dependencies
            Set<Artifact> directDependencyArtifacts = createDirectDependencyArtifacts(resolvedProject);

            // TODO .... understand why this is working ... :-)
            // why projectBuilder doesn't resolve and set in proper way the project's artifacts
            if (directDependencyArtifacts.size()
                            >= resolvedProject.getArtifacts().size()
                    && directDependencyArtifacts.stream().noneMatch(a -> a.getVersion() == null)) {
                resolvedProject.setArtifacts(directDependencyArtifacts);
            }

            resolvedProjects.add(resolvedProject);
        }
        return resolvedProjects;
    }

    /**
     * Creates an artifact for each dependency declared in the project's model, as Maven 3 creates the direct
     * dependency artifacts of a project.
     *
     * @param project the project
     * @return the artifacts of the project's direct dependencies, in declaration order
     * @throws InvalidVersionSpecificationException if a dependency version is not a valid version specification
     */
    private Set<Artifact> createDirectDependencyArtifacts(MavenProject project)
            throws InvalidVersionSpecificationException {
        Set<Artifact> artifacts = new LinkedHashSet<>();
        for (Dependency dependency : project.getDependencies()) {
            if (dependency.getVersion() == null) {
                continue;
            }
            artifacts.add(new DefaultArtifact(
                    dependency.getGroupId(),
                    dependency.getArtifactId(),
                    VersionRange.createFromVersionSpec(dependency.getVersion()),
                    dependency.getScope(),
                    dependency.getType(),
                    dependency.getClassifier(),
                    artifactHandlerManager.getArtifactHandler(dependency.getType()),
                    dependency.isOptional()));
        }
        return artifacts;
    }

    protected static Map<String, MavenProject> getProjectsAsMap(List<MavenProject> reactorProjects) {
        Map<String, MavenProject> map = new HashMap<>();
        for (MavenProject project : reactorProjects) {
            map.put(ArtifactUtils.versionlessKey(project.getGroupId(), project.getArtifactId()), project);
        }
        return map;
    }

    protected void comparePomFiles(List<MavenProject> reactorProjects) throws IOException {
        comparePomFiles(reactorProjects, true);
    }

    protected void comparePomFiles(List<MavenProject> reactorProjects, boolean normalizeLineEndings)
            throws IOException {
        comparePomFiles(reactorProjects, "", normalizeLineEndings);
    }

    protected void comparePomFiles(List<MavenProject> reactorProjects, String expectedFileSuffix) throws IOException {
        comparePomFiles(reactorProjects, expectedFileSuffix, true);
    }

    protected void comparePomFiles(
            List<MavenProject> reactorProjects, String expectedFileSuffix, boolean normalizeLineEndings)
            throws IOException {
        for (MavenProject project : reactorProjects) {
            comparePomFiles(project, expectedFileSuffix, normalizeLineEndings);
        }
    }

    protected void comparePomFiles(MavenProject project, String expectedFileSuffix) throws IOException {
        comparePomFiles(project, expectedFileSuffix, true);
    }

    protected void comparePomFiles(MavenProject project, String expectedFileSuffix, boolean normalizeLineEndings)
            throws IOException {
        File actualFile = project.getFile();
        File expectedFile = new File(actualFile.getParentFile(), "expected-pom" + expectedFileSuffix + ".xml");

        comparePomFiles(expectedFile, actualFile, normalizeLineEndings, false);
    }

    protected void comparePomFiles(
            File expectedFile, File actualFile, boolean normalizeLineEndings, boolean ignoreComments)
            throws IOException {
        StringBuilder sb = new StringBuilder("Check the transformed POM " + actualFile);
        sb.append(System.lineSeparator());

        final String remoteRepositoryURL = getRemoteRepositoryURL();

        DiffBuilder diffBuilder = DiffBuilder.compare(expectedFile)
                .withDocumentBuilderFactory(DOCUMENT_BUILDER_FACTORY)
                .withTest(actualFile);
        if (normalizeLineEndings) {
            diffBuilder = diffBuilder.normalizeWhitespace();
        }
        if (ignoreComments) {
            diffBuilder.ignoreComments();
        }
        // Order of elements has changed between M2 and M3, so match by name
        diffBuilder
                .withNodeMatcher(new DefaultNodeMatcher(ElementSelectors.byName))
                .checkForSimilar();

        diffBuilder.withDifferenceEvaluator(new DifferenceEvaluator() {
            @Override
            public ComparisonResult evaluate(Comparison comparison, ComparisonResult outcome) {
                if ("${remoterepo}".equals(comparison.getControlDetails().getValue())
                        && remoteRepositoryURL.equals(
                                comparison.getTestDetails().getValue())) {
                    return ComparisonResult.EQUAL;
                } else if (outcome == ComparisonResult.DIFFERENT
                        && comparison.getType() == ComparisonType.CHILD_NODELIST_SEQUENCE) {
                    // Order of elements has changed between M2 and M3
                    return ComparisonResult.EQUAL;
                } else if (outcome == ComparisonResult.DIFFERENT
                        && comparison.getType() == ComparisonType.TEXT_VALUE
                        && "${project.build.directory}/site"
                                .equals(comparison.getTestDetails().getValue())) {
                    // M2 was target/site, M3 is ${project.build.directory}/site
                    return ComparisonResult.EQUAL;
                } else {
                    return outcome;
                }
            }
        });

        Diff diff = diffBuilder.build();

        sb.append(diff.toString());

        assertFalse(diff.hasDifferences(), sb.toString());
    }

    private File copyRemoteRepository() throws IOException {
        Path from = getTestFile("src/test/remote-repository").toPath();
        Path to = getTestFile("target/remote-repository").toPath();
        Files.walkFileTree(from, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Path target = to.resolve(from.relativize(file));
                Files.createDirectories(target.getParent());
                Files.copy(file, target, StandardCopyOption.REPLACE_EXISTING);
                return FileVisitResult.CONTINUE;
            }
        });
        return to.toFile();
    }

    private String getRemoteRepositoryURL() throws IOException {
        File testFile = getTestFile("src/test/remote-repository");
        if (testFile.getAbsolutePath().equals(testFile.getCanonicalPath())) {
            return "file://"
                    + getTestFile("src/test/remote-repository")
                            .getAbsolutePath()
                            .replace('\\', '/');
        }
        return "file://"
                + getTestFile("src/test/remote-repository").getCanonicalPath().replace('\\', '/');
    }

    public static String getPath(File file) throws IOException {
        return file.toPath().toRealPath(LinkOption.NOFOLLOW_LINKS).toString();
    }

    /**
     * WorkspaceReader to find versions and artifacts from reactor
     */
    private static final class SimpleReactorWorkspaceReader implements WorkspaceReader {
        private final List<MavenProject> reactorProjects;

        private SimpleReactorWorkspaceReader(List<MavenProject> reactorProjects) {
            this.reactorProjects = reactorProjects;
        }

        @Override
        public WorkspaceRepository getRepository() {
            return null;
        }

        @Override
        public List<String> findVersions(org.eclipse.aether.artifact.Artifact artifact) {
            for (MavenProject mavenProject : reactorProjects) {
                if (Objects.equals(
                        artifact.toString(), mavenProject.getArtifact().toString())) {
                    return Collections.singletonList(mavenProject.getArtifact().getVersion());
                }
            }
            return Collections.emptyList();
        }

        @Override
        public File findArtifact(org.eclipse.aether.artifact.Artifact artifact) {
            for (MavenProject mavenProject : reactorProjects) {
                String pom = mavenProject.getGroupId() + ':' + mavenProject.getArtifactId() + ":pom:"
                        + mavenProject.getVersion();
                if (Objects.equals(artifact.toString(), pom)) {
                    return mavenProject.getFile();
                } else if (Objects.equals(
                        artifact.toString(), mavenProject.getArtifact().toString())) {
                    // just an existing, content doesn't matter
                    return mavenProject.getFile();
                }
            }
            return null;
        }
    }
}
