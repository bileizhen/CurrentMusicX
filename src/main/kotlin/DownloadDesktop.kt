import java.io.File

internal fun Library.downloadFolder()=pick(FileChoice.DOWNLOAD).firstOrNull()?.takeIf{it.isDirectory}
