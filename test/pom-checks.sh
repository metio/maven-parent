#!/bin/sh
# SPDX-FileCopyrightText: The maven-parent Authors
# SPDX-License-Identifier: 0BSD

# Checks of this POM that Maven itself does not make: the enforced minimum
# Maven version covers every plugin the parent binds, the SCM URLs reach the
# repository, the versions-maven-plugin ignore rules reject pre-releases, and
# pmd:check fails on violations of every PMD priority.
# Needs mvn, git and jshell on PATH and network access.
set -eu
cd "$(dirname "$0")/.."
mkdir -p target
# The release profile binds plugins of its own, so its prerequisites count too.
mvn -q -B --activate-profiles release help:effective-pom -Doutput=target/effective-pom.xml
exec jshell --execution local -J-Dpom=target/effective-pom.xml test/PomChecks.jsh
