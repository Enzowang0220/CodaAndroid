// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class DistributionNoticesTest {
    private val root = File(System.getProperty("coda.projectDir") ?: ".")

    @Test fun kotlinSourcesIncludeFileLevelLicenseIdentifiers() {
        val files = root.resolve("app/src").walkTopDown().filter { it.isFile && it.extension == "kt" } +
            sequenceOf(root.resolve("app/build.gradle.kts"), root.resolve("settings.gradle.kts"))
        val missing = files.filterNot { file ->
            file.useLines { it.firstOrNull()?.matches(Regex("// SPDX-License-Identifier: .+")) == true }
        }.map { it.relativeTo(root) }.toList()
        assertTrue("Missing SPDX header in $missing", missing.isEmpty())
    }

    @Test fun distributedLicensesAndNoticeLinksResolve() {
        val notice = root.resolve("NOTICE.md").readText()
        for (path in listOf("LICENSE", "icloud/LICENSE", "third_party/quickjs-wrapper/LICENSE",
            "ThirdPartyNotices/README.md", "ThirdPartyNotices/MeloX-LICENSE")) {
            assertTrue("Missing reference to $path", "($path)" in notice)
        }
        for (link in Regex("""\]\(([^)]+)\)""").findAll(notice)) {
            val path = link.groupValues[1]
            if (!path.startsWith("https://")) assertTrue("Broken notice link: $path", root.resolve(path).exists())
        }
    }
}
