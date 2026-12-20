 [ComImport,Guid("000214F9-0000-0000-C000-000000000046"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
 interface ShellLink{
  void GetPath([Out,MarshalAs(UnmanagedType.LPWStr)]StringBuilder path,int len,IntPtr data,uint flags);
  void GetIDList();void SetIDList();void GetDescription();void SetDescription([MarshalAs(UnmanagedType.LPWStr)]string desc);
  void GetWorkingDirectory();void SetWorkingDirectory([MarshalAs(UnmanagedType.LPWStr)]string path);
  void GetArguments();void SetArguments([MarshalAs(UnmanagedType.LPWStr)]string args);
  void GetHotkey();void SetHotkey();void GetShowCmd();void SetShowCmd(int cmd);
  void GetIconLocation();void SetIconLocation([MarshalAs(UnmanagedType.LPWStr)]string path,int index);
  void SetRelativePath();void Resolve();void SetPath([MarshalAs(UnmanagedType.LPWStr)]string path);
 }
 static void Shortcut(bool desktop,bool delete){
  string dir=Environment.GetFolderPath(desktop?Environment.SpecialFolder.DesktopDirectory:Environment.SpecialFolder.Programs,Environment.SpecialFolderOption.Create);
  if(string.IsNullOrWhiteSpace(dir))throw new IOException("无法读取开始菜单或桌面位置。");
  string link=Path.Combine(dir,"流声音乐.lnk"),exe=Path.Combine(Root,App);
  if(delete&&!File.Exists(link))return;
  if(!delete&&File.Exists(link))throw new IOException("已经存在名为“流声音乐”的快捷方式，请先重命名。");
  var obj=Activator.CreateInstance(Type.GetTypeFromCLSID(new Guid("00021401-0000-0000-C000-000000000046")));
  var l=(ShellLink)obj;
  var file=(System.Runtime.InteropServices.ComTypes.IPersistFile)obj;
  try{
   if(delete){
    file.Load(link,0);
    var target=new StringBuilder(1024);
    l.GetPath(target,target.Capacity,IntPtr.Zero,4);
    if(string.Equals(target.ToString(),exe,StringComparison.OrdinalIgnoreCase))File.Delete(link);
   }else{
    l.SetPath(exe);l.SetWorkingDirectory(Root);l.SetIconLocation(exe,0);l.SetDescription("流声音乐");file.Save(link,true);
   }
  }finally{Marshal.FinalReleaseComObject(obj);}
 }
