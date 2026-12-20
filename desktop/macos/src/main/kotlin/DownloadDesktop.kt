import java.io.File

internal fun Library.downloadFolder():File?{
 val dialog=java.awt.FileDialog(null as java.awt.Frame?,"选择歌曲下载目录",java.awt.FileDialog.LOAD)
 val key="apple.awt.fileDialogForDirectories"
 val old=System.getProperty(key)
 return try{
  System.setProperty(key,"true");dialog.isVisible=true
  dialog.files.firstOrNull()?.takeIf{it.isDirectory}
 }finally{
  if(old==null)System.clearProperty(key) else System.setProperty(key,old)
  dialog.dispose()
 }
}
