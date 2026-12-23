package com.ketvoice.app

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

/**
 * 9.2: the handwritten profile asks Android to compile the app's hot code ahead of time. A line whose class was renamed
 * or removed does nothing, silently: every line must still name a class, or a package that has some, among those the app is built from.
 */
class BaselineProfileTest {
    /** Class names (with slashes) of everything on the tests' class path. */
    private val classes: Set<String> by lazy {
        System.getProperty("java.class.path").split(File.pathSeparator).map(::File).filter { it.exists() }.flatMapTo(HashSet()) { root ->
            if (root.isDirectory) root.walkTopDown().filter { it.extension == "class" }.map { it.relativeTo(root).invariantSeparatorsPath.removeSuffix(".class") }.toList()
            else if (root.extension == "jar") ZipFile(root).use { zip -> zip.entries().asSequence().map { it.name }.filter { it.endsWith(".class") }.map { it.removeSuffix(".class") }.toList() }
            else emptyList()
        }
    }

    @Test fun everyLineNamesSomethingThatExists() {
        val rules = File("src/main/baseline-prof.txt").readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        assertTrue(rules.size > 50)
        val shape = Regex("^[HSP]*L([\\w/$]+?)(/\\*\\*)?;(->\\*\\*\\(\\*\\*\\)\\*\\*)?$")
        val dead = rules.filter { line ->
            val m = shape.matchEntire(line) ?: return@filter true
            val name = m.groupValues[1]
            if (m.groupValues[2].isEmpty()) name !in classes else classes.none { it.startsWith("$name/") }
        }
        assertTrue("lines that name nothing: $dead", dead.isEmpty())
    }

    /** What a start and a first sound go through, and carries no profile of its own, is asked for here. */
    @Test fun theLibrariesWithoutAProfileAreCovered() {
        val text = File("src/main/baseline-prof.txt").readText()
        for (name in listOf("androidx/media3/exoplayer", "androidx/media3/session", "com/kyant/backdrop", "com/google/gson", "com/ketvoice/app"))
            assertTrue(name, Regex("(?m)^[HSP]+L$name/\\*\\*;->").containsMatchIn(text))
    }
}
