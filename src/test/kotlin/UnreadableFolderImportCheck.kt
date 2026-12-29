import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.PosixFilePermission

/** Blocks listing of [dir] and returns the action that restores it. */
private fun lock(dir: Path): () -> Unit {
    val posix = Files.getFileAttributeView(dir, PosixFileAttributeView::class.java)
    if (posix != null) {
        val before = posix.readAttributes().permissions()
        posix.setPermissions(emptySet<PosixFilePermission>())
        return { posix.setPermissions(before) }
    }
    val acl = Files.getFileAttributeView(dir, AclFileAttributeView::class.java) ?: return {}
    val before = acl.acl
    val deny = AclEntry.newBuilder().setType(AclEntryType.DENY).setPrincipal(acl.owner)
        .setPermissions(AclEntryPermission.LIST_DIRECTORY).build()
    val user = runCatching {
        dir.fileSystem.userPrincipalLookupService.lookupPrincipalByName(System.getProperty("user.name"))
    }.getOrNull()
    acl.acl = listOfNotNull(deny, user?.let { AclEntry.newBuilder(deny).setPrincipal(it).build() }) + before
    return { acl.acl = before }
}

/** One folder without read permission must not fail the import of everything around it. */
internal fun unreadableFolderImportCheck() {
    val root = Files.createTempDirectory("import-check-")
    var unlock = {}
    try {
        val songs = listOf("a.mp3", "sub/b.flac", "z/c.m4a").map { root.resolve(it) }
        for (song in songs) {
            Files.createDirectories(song.parent)
            Files.write(song, byteArrayOf(1))
        }
        Files.write(root.resolve("notes.txt"), byteArrayOf(1))
        Files.write(root.resolve(".hidden.mp3"), byteArrayOf(1))
        val link = root.resolve("link.mp3")
        val hasLink = runCatching { Files.createSymbolicLink(link, songs.first()) }.isSuccess
        val expected = songs.map { it.toFile().absoluteFile }.sorted()
        check(collectAudio(listOf(root.toFile())) == Batch(expected, 0))
        // Unsupported, hidden, and symlinked entries must be filtered inside the visitor rather than retained.
        val visited = mutableListOf<File>()
        val retained = filesUnder(root, keep = { file ->
            visited += file
            file.isFile && !file.name.startsWith(".") && !Files.isSymbolicLink(file.toPath()) &&
                file.extension.lowercase() in formats
        }) {}
        check(visited.any { it.name == "notes.txt" } && visited.any { it.name == ".hidden.mp3" })
        check(!hasLink || visited.any { it.name == "link.mp3" })
        check(retained.map { it.absoluteFile }.sorted() == expected)

        val blocked = Files.createDirectory(root.resolve("locked"))
        Files.write(blocked.resolve("d.mp3"), byteArrayOf(1))
        unlock = lock(blocked)
        if (runCatching { Files.newDirectoryStream(blocked).close() }.isSuccess) {
            println("SKIP UnreadableFolderImportCheck (this user can read every folder)")
            return
        }
        check(collectAudio(listOf(root.toFile())) == Batch(expected, 0, skipped = 1))
        // Nothing can be imported when the chosen folder itself is unreadable or gone.
        check(runCatching { collectAudio(listOf(blocked.toFile())) }.isFailure)
        check(runCatching { collectAudio(listOf(File(root.toFile(), "missing"))) }.isFailure)
    } finally {
        unlock()
        root.toFile().deleteRecursively()
    }
    println("PASS UnreadableFolderImportCheck")
}
