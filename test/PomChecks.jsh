// SPDX-FileCopyrightText: The maven-parent Authors
// SPDX-License-Identifier: 0BSD

import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;
import javax.xml.parsers.*;
import org.w3c.dom.*;

List<String> failures = new ArrayList<>();

Document parse(java.io.InputStream in) throws Exception {
    var factory = DocumentBuilderFactory.newInstance();
    factory.setNamespaceAware(false);
    return factory.newDocumentBuilder().parse(in);
}

Element child(Element parent, String name) {
    for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
        if (n instanceof Element e && e.getTagName().equals(name)) return e;
    }
    return null;
}

String text(Element parent, String name) {
    Element e = child(parent, name);
    return e == null ? null : e.getTextContent().trim();
}

List<Element> children(Element parent, String name) {
    List<Element> list = new ArrayList<>();
    if (parent == null) return list;
    for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
        if (n instanceof Element e && e.getTagName().equals(name)) list.add(e);
    }
    return list;
}

int compareVersions(String a, String b) {
    String[] x = a.split("[.-]"), y = b.split("[.-]");
    for (int i = 0; i < Math.max(x.length, y.length); i++) {
        int p = i < x.length ? Integer.parseInt(x[i]) : 0;
        int q = i < y.length ? Integer.parseInt(y[i]) : 0;
        if (p != q) return Integer.compare(p, q);
    }
    return 0;
}

int run(String... command) throws Exception {
    return new ProcessBuilder(command).inheritIO().start().waitFor();
}

Element project = parse(Files.newInputStream(Path.of(System.getProperty("pom")))).getDocumentElement();
Element build = child(project, "build");

// The enforced minimum Maven version covers every plugin the parent binds.
String minMaven = text(child(project, "properties"), "global.minMavenVersion");
Path repository = Path.of(System.getProperty("user.home"), ".m2", "repository");
for (Element plugin : children(child(build, "plugins"), "plugin")) {
    String g = text(plugin, "groupId"), a = text(plugin, "artifactId"), v = text(plugin, "version");
    if (g == null) g = "org.apache.maven.plugins";
    Path jar = repository.resolve(g.replace('.', '/')).resolve(a).resolve(v).resolve(a + "-" + v + ".jar");
    if (!Files.exists(jar) && run("mvn", "-q", "-B", "dependency:get", "-Dtransitive=false",
            "-Dartifact=" + g + ":" + a + ":" + v + ":maven-plugin") != 0) {
        failures.add("cannot resolve " + g + ":" + a + ":" + v);
        continue;
    }
    try (var zip = new ZipFile(jar.toFile())) {
        Element descriptor = parse(zip.getInputStream(zip.getEntry("META-INF/maven/plugin.xml"))).getDocumentElement();
        String required = text(descriptor, "requiredMavenVersion");
        if (required != null && compareVersions(required, minMaven) > 0) {
            failures.add(a + " " + v + " requires Maven " + required + " but global.minMavenVersion is " + minMaven);
        }
    }
}

// The SCM URLs reach the repository.
Element scm = child(project, "scm");
String connection = text(scm, "connection").replaceFirst("^scm:git:", "");
String developerConnection = text(scm, "developerConnection").replaceFirst("^scm:git:", "");
if (!connection.startsWith("https://")) {
    failures.add("scm connection " + connection + " is not an https URL");
} else if (run("git", "ls-remote", "--exit-code", connection, "HEAD") != 0) {
    failures.add("scm connection " + connection + " is unreachable");
}
// An scp-style SSH URL separates host and path with a colon; without it git reads a local path.
if (!developerConnection.matches("ssh://git@github\\.com/.+\\.git|git@github\\.com:.+\\.git")) {
    failures.add("scm developerConnection " + developerConnection + " is not a GitHub SSH URL");
}

// The versions-maven-plugin ignore rules reject pre-releases and keep releases.
Element versionsPlugin = children(child(child(build, "pluginManagement"), "plugins"), "plugin").stream().filter(p -> "versions-maven-plugin".equals(text(p, "artifactId"))).findFirst().orElseThrow();
List<Pattern> ignored = new ArrayList<>();
for (Element rule : children(child(child(child(versionsPlugin, "configuration"), "ruleSet"), "ignoreVersions"), "ignoreVersion")) {
    if ("regex".equals(text(rule, "type"))) ignored.add(Pattern.compile(text(rule, "version")));
}
for (String preRelease : List.of("1.0.0-alpha1", "1.0.0-beta2", "6.2.0-M1", "5.3.0.M2", "8.0.0.CR3", "2.0.RC1", "2.0-rc1", "1.0-milestone-1")) {
    if (ignored.stream().noneMatch(p -> p.matcher(preRelease).matches())) {
        failures.add("versions-maven-plugin offers pre-release " + preRelease);
    }
}
for (String release : List.of("6.1.0", "6.0.0.Final", "2.25.3", "1.0.0.RELEASE", "42.7.4")) {
    if (ignored.stream().anyMatch(p -> p.matcher(release).matches())) {
        failures.add("versions-maven-plugin ignores release " + release);
    }
}

// pmd:check fails the build on violations of every PMD priority.
Element pmdPlugin = children(child(child(build, "pluginManagement"), "plugins"), "plugin").stream().filter(p -> "maven-pmd-plugin".equals(text(p, "artifactId"))).findFirst().orElseThrow();
List<Element> pmdConfigurations = new ArrayList<>(children(pmdPlugin, "configuration"));
for (Element execution : children(child(pmdPlugin, "executions"), "execution")) pmdConfigurations.addAll(children(execution, "configuration"));
for (Element configuration : pmdConfigurations) {
    String priority = text(configuration, "failurePriority");
    if (!"5".equals(priority)) failures.add("maven-pmd-plugin failurePriority is " + priority + ", so violations above it pass pmd:check; 5 fails on every PMD priority");
}

failures.forEach(f -> System.err.println("FAIL: " + f));
System.out.println(failures.isEmpty() ? "pom checks passed" : failures.size() + " pom check(s) failed");
/exit failures.isEmpty() ? 0 : 1
