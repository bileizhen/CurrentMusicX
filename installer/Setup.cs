using System;
using System.IO;
using System.IO.Compression;
using System.Text;
using System.Linq;
using System.Reflection;
using System.Diagnostics;
using System.Collections.Generic;
using System.Runtime.InteropServices;
using System.Threading;
using System.Threading.Tasks;
using Microsoft.Win32;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Markup;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Interop;
using System.Security.Cryptography;
[assembly:AssemblyTitle("CurrentMusic Setup")]
[assembly:AssemblyProduct("流声音乐")]
[assembly:AssemblyVersion("1.6.27.0")]
[assembly:AssemblyFileVersion("1.6.27.0")]

static class Setup {
#if REMOVE
 static readonly bool Remove=true;
#else
 static readonly bool Remove=false;
#endif
 const string Key=@"Software\Microsoft\Windows\CurrentVersion\Uninstall\CurrentMusic.Desktop";
 const string App="CurrentMusic.exe", Un="Uninstall.exe";
 static readonly Assembly Self=Assembly.GetExecutingAssembly();
 static readonly bool Win11=Environment.OSVersion.Version.Build>=22000;
 static readonly string Default=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"Programs","CurrentMusic");
 static string Root,Installed;
 static Window win;
 static bool busy,finished;
 static Stream Resource(string name)=>Self.GetManifestResourceStream(name);
 static string Read(string name){using(var r=new StreamReader(Resource(name)))return r.ReadToEnd();}
 static readonly Dictionary<string,string> Files=Read("files").Split(new[]{'\n'},StringSplitOptions.RemoveEmptyEntries).ToDictionary(l=>l.Substring(65).TrimEnd('\r').Replace('/','\\'),l=>l.Substring(0,64),StringComparer.OrdinalIgnoreCase);
 static string Hash(string file){using(var f=File.OpenRead(file))using(var h=SHA256.Create())return BitConverter.ToString(h.ComputeHash(f)).Replace("-","").ToLowerInvariant();}
 static string Quote(string path)=>"\""+path+"\"";
 static T Get<T>(string name) where T:class => (T)win.FindName(name);
 static string Registered(){using(var k=Registry.CurrentUser.OpenSubKey(Key))return k?.GetValue("InstallLocation") as string;}
 static bool Exists(string dir)=>!string.IsNullOrEmpty(dir)&&File.Exists(Path.Combine(dir,Un));
 static void GuardPath(string dir){
  if(string.IsNullOrEmpty(dir)||dir.Length>151||dir.Length<4||dir[1]!=':'||dir[2]!='\\'||dir.IndexOfAny(new[]{';','*','?','"','<','>','|'})>=0||dir.Substring(2).Contains(":"))
   throw new IOException("请选择本机磁盘上较短的文件夹路径，路径不能含有分号。");
  if(Path.GetFullPath(dir)!=dir||dir.Split('\\').Any(s=>s.EndsWith(".")||s.EndsWith(" ")))throw new IOException("请选择有效的文件夹。");
  if(File.Exists(dir))throw new IOException("该位置已有同名文件，请更改位置。");
  if(Directory.Exists(dir)&&(File.GetAttributes(dir)&FileAttributes.ReparsePoint)!=0)throw new IOException("请勿选择链接目录。");
 }
 static long Available(string path){
  var disk=new DriveInfo(Path.GetPathRoot(path));
  if(!disk.IsReady||disk.DriveType==DriveType.Network)throw new IOException("请选择可用的本机磁盘。");
  return disk.AvailableFreeSpace;
 }
 static string Destination(string path){
  string p=path.Trim().Trim('"').Replace('/','\\').TrimEnd('\\');
  GuardPath(p);
  if(Exists(Registered())){
   if(!string.Equals(p,Registered(),StringComparison.OrdinalIgnoreCase)||!File.Exists(Path.Combine(p,App))||
      !File.Exists(Path.Combine(p,@"app\CurrentMusicWindows.jar")))throw new IOException("请使用原安装位置升级流声音乐。");
  }else if(Directory.Exists(p)&&Directory.EnumerateFileSystemEntries(p).Any())throw new IOException("此目录不是空目录，请选一个新位置。");
  if(Available(p)<360L*1024*1024)throw new IOException("磁盘空间不足，请至少留出 360 MB。");
  return p;
 }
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
 static void Install(bool desktop,Action<int> progress){
  bool upgrade=Exists(Registered());
  Root=Destination(Root);
  string stage=Path.Combine(Path.GetDirectoryName(Root),".cm-"+Guid.NewGuid().ToString("N"));
  string backup=stage+"-previous";
  var saved=new Stack<string>();
  var added=new Stack<string>();
  var dirs=new Stack<string>();
  bool moved=false,start=false,desk=false,reg=false;
  try{
   Directory.CreateDirectory(stage);
   using(var zip=new ZipArchive(Resource("payload"),ZipArchiveMode.Read)){
    int n=0;
    long total=zip.Entries.Sum(e=>e.Length),done=0;
    foreach(var e in zip.Entries){
     var relative=e.FullName.Substring(13).Replace('/','\\');
     if(!e.FullName.StartsWith("CurrentMusic/",StringComparison.Ordinal)||!Files.ContainsKey(relative))throw new InvalidDataException();
     var path=Path.Combine(stage,relative);
     Directory.CreateDirectory(Path.GetDirectoryName(path));
     using(var source=e.Open())using(var f=new FileStream(path,FileMode.CreateNew,FileAccess.Write))source.CopyTo(f);
     if(Hash(path)!=Files[relative])throw new InvalidDataException("安装文件校验失败，请重新下载安装器。");
     n++;done+=e.Length;progress((int)(done*95/total));
    }
    if(n!=Files.Count)throw new InvalidDataException();
   }
   using(var u=Resource("remove"))using(var f=File.Create(Path.Combine(stage,Un)))u.CopyTo(f);
   if(upgrade){
    CheckStopped();
    // Only touch paths owned by this release. Keep user files and shortcuts in place.
    foreach(string rel in Files.Keys.Concat(new[]{Un})){
     string path=Path.Combine(Root,rel);
     string parent=Path.GetDirectoryName(path);
     var missing=new Stack<string>();
     while(!Directory.Exists(parent)){
      missing.Push(parent);
      parent=Path.GetDirectoryName(parent);
     }
     if(!Safe(parent))throw new IOException("安装目录中存在链接，请检查安装位置。");
     while(missing.Count>0){
      string folder=missing.Pop();
      Directory.CreateDirectory(folder);dirs.Push(folder);
     }
     if(File.Exists(path)){
      if(!Safe(path))throw new IOException("不能覆盖链接文件。");
      var old=Path.Combine(backup,rel);
      Directory.CreateDirectory(Path.GetDirectoryName(old));
      File.Move(path,old);saved.Push(rel);
     }
     File.Move(Path.Combine(stage,rel),path);added.Push(path);
    }
    using(var k=Registry.CurrentUser.OpenSubKey(Key,true)){
     if(k==null||Registered()!=Root)throw new IOException("安装记录已更改。");
     k.SetValue("DisplayVersion","1.6.27");
    }
    try{Directory.Delete(backup,true);}catch(IOException){}catch(UnauthorizedAccessException){}
    return;
   }
   bool empty=Directory.Exists(Root);
   if(empty)Directory.Delete(Root,false);
   try{Directory.Move(stage,Root);moved=true;}catch{if(empty)Directory.CreateDirectory(Root);throw;}
   Shortcut(false,false);start=true;
   if(desktop){Shortcut(true,false);desk=true;}
   using(var k=Registry.CurrentUser.CreateSubKey(Key)){
    reg=true;k.SetValue("DisplayName","流声音乐 (CurrentMusic)");k.SetValue("DisplayVersion","1.6.27");
    k.SetValue("InstallLocation",Root);k.SetValue("DisplayIcon",Path.Combine(Root,App));
    k.SetValue("UninstallString",Quote(Path.Combine(Root,Un)));k.SetValue("QuietUninstallString",Quote(Path.Combine(Root,Un))+" /quiet");
    k.SetValue("NoModify",1);k.SetValue("NoRepair",1);k.SetValue("EstimatedSize",310000);
   }
   progress(100);
  }catch{
   if(upgrade){
    foreach(var path in added)File.Delete(path);
    foreach(var rel in saved)File.Move(Path.Combine(backup,rel),Path.Combine(Root,rel));
    foreach(var dir in dirs)if(!Directory.EnumerateFileSystemEntries(dir).Any())Directory.Delete(dir);
    if(Directory.Exists(backup))Directory.Delete(backup,true);
   }
   if(reg)Registry.CurrentUser.DeleteSubKeyTree(Key,false);
   if(desk)Shortcut(true,true);
   if(start)Shortcut(false,true);
   if(moved)DeletePayload(_=>{});
   throw;
  }finally{try{if(Directory.Exists(stage))Directory.Delete(stage,true);}catch(IOException){}catch(UnauthorizedAccessException){}}
 }
 static bool Safe(string path){
  for(string p=path;p!=null&&p.Length>=Root.Length;p=Path.GetDirectoryName(p))
   if((File.GetAttributes(p)&FileAttributes.ReparsePoint)!=0)return false;
  return true;
 }
 static void DeletePayload(Action<int> progress){
  var dirs=new HashSet<string>();
  int n=0;
  foreach(var entry in Files){
   string path=Path.Combine(Root,entry.Key);
   if(File.Exists(path)&&Safe(path)&&Hash(path)==entry.Value)File.Delete(path);
   for(var p=Path.GetDirectoryName(path);p.Length>Root.Length;p=Path.GetDirectoryName(p))dirs.Add(p);
   progress(++n*98/Files.Count);
  }
  foreach(var d in dirs.OrderByDescending(s=>s.Length))
   if(Directory.Exists(d)&&Safe(d)&&!Directory.EnumerateFileSystemEntries(d).Any())Directory.Delete(d);
  File.Delete(Path.Combine(Root,Un));
  if(!Directory.EnumerateFileSystemEntries(Root).Any())Directory.Delete(Root);
 }
 static void CheckStopped(){
  foreach(var name in new[]{"CurrentMusic","CurrentMusicHost","javaw","java"})
  foreach(var p in Process.GetProcessesByName(name)){
   string file=null;try{file=p.MainModule.FileName;}catch{}finally{p.Dispose();}
   if(file!=null&&file.StartsWith(Root+"\\",StringComparison.OrdinalIgnoreCase))throw new IOException("请先从托盘彻底退出流声音乐，然后重试。");
  }
 }
 static void Uninstall(Action<int> progress){
  GuardPath(Root);
  if(Registered()!=Root||!Exists(Root)||Hash(Self.Location)!=Hash(Path.Combine(Root,Un)))throw new IOException("未找到对应的安装记录。");
  CheckStopped();
  Shortcut(false,true);Shortcut(true,true);
  DeletePayload(progress);
  Registry.CurrentUser.DeleteSubKeyTree(Key,false);progress(100);
 }
 [DllImport("dwmapi.dll")] static extern int DwmSetWindowAttribute(IntPtr w,int key,ref int value,int size);
 [DllImport("dwmapi.dll")] static extern int DwmExtendFrameIntoClientArea(IntPtr w,ref Margins margins);
 [StructLayout(LayoutKind.Sequential)] struct Margins{public int left,right,top,bottom;}
 static void SetFrame(IntPtr w,bool dark){
  int theme=dark?1:0;
  if(DwmSetWindowAttribute(w,20,ref theme,4)!=0)DwmSetWindowAttribute(w,19,ref theme,4);
  if(!Win11)return;
  int round=2;
  DwmSetWindowAttribute(w,33,ref round,4);
  int mica=2;
  if(!SystemParameters.HighContrast && DwmSetWindowAttribute(w,38,ref mica,4)==0){
   var m=new Margins{left=-1,right=-1,top=-1,bottom=-1};
   if(DwmExtendFrameIntoClientArea(w,ref m)==0){
    HwndSource.FromHwnd(w).CompositionTarget.BackgroundColor=Colors.Transparent;
    win.Background=new SolidColorBrush(Color.FromArgb(202,(byte)(dark?27:245),(byte)(dark?29:248),(byte)(dark?33:252)));
   }
  }
 }
 [ComImport,Guid("d57c7288-d4ad-4768-be02-9d969532d960"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
 interface Dialog{
  [PreserveSig]int Show(IntPtr owner);
  void SetFileTypes();void SetFileTypeIndex();void GetFileTypeIndex();void Advise();void Unadvise();
  void SetOptions(uint flags);void GetOptions(out uint flags);void SetDefaultFolder();void SetFolder();void GetFolder();
  void GetCurrentSelection();void SetFileName();void GetFileName();void SetTitle([MarshalAs(UnmanagedType.LPWStr)]string title);
  void SetOkButtonLabel([MarshalAs(UnmanagedType.LPWStr)]string label);void SetFileNameLabel();void GetResult(out Item result);
 }
 [ComImport,Guid("43826d1e-e718-42ee-bc55-a1e261c37bfe"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
 interface Item{
  void BindToHandler();void GetParent();void GetDisplayName(uint mode,[MarshalAs(UnmanagedType.LPWStr)]out string path);
 }
 static void Browse(){
  var dlg=(Dialog)Activator.CreateInstance(Type.GetTypeFromCLSID(new Guid("DC1C5A9C-E88A-4DDE-A5A1-60F82A20AEF7")));
  try{
   dlg.GetOptions(out uint flags);dlg.SetOptions(flags|0x20|0x40|0x800|0x8);
   dlg.SetTitle("选择安装位置 · 将自动创建 CurrentMusic 文件夹");dlg.SetOkButtonLabel("选择文件夹");
   int hr=dlg.Show(new WindowInteropHelper(win).Handle);
   if(hr==unchecked((int)0x800704c7))return;
   Marshal.ThrowExceptionForHR(hr);dlg.GetResult(out Item item);
   try{
    item.GetDisplayName(0x80058000,out string path);
    Get<TextBox>("Folder").Text=string.Equals(Path.GetFileName(path),"CurrentMusic",StringComparison.OrdinalIgnoreCase)?path:Path.Combine(path,"CurrentMusic");
   }finally{Marshal.FinalReleaseComObject(item);}
  }finally{Marshal.FinalReleaseComObject(dlg);}
 }
 static void Warn(string message){
  var block=Get<TextBlock>("Warning");block.Text=message;block.Visibility=string.IsNullOrEmpty(message)?Visibility.Collapsed:Visibility.Visible;
 }
 static void Refresh(){
  var box=Get<TextBox>("Folder");
  var disk=Get<TextBlock>("Disk");
  var go=Get<Button>("Go");
  box.ToolTip=box.Text;
  try{

   Root=Destination(box.Text);
   disk.Text="需要 360 MB     ·     "+Root.Substring(0,2)+" 可用 "+(Available(Root)/1073741824.0).ToString("0.0")+" GB";
   Warn("");go.IsEnabled=true;
  }catch(Exception e){Warn(e.Message);disk.Text="需要 360 MB";go.IsEnabled=false;}
 }
 static string Explain(Exception ex)=>ex is UnauthorizedAccessException?"没有此位置的写入权限，请选择个人文件夹。":ex.Message;
 static async void Run(){
  if(busy)return;
  if(finished){
   if(!Remove)try{Process.Start(new ProcessStartInfo(Path.Combine(Root,App)){WorkingDirectory=Root});}catch(Exception ex){Warn(Explain(ex));return;}
   win.Close();return;
  }
  if(!Remove){Refresh();if(!Get<Button>("Go").IsEnabled)return;}
  var go=Get<Button>("Go");var back=Get<Button>("Back");var bar=Get<ProgressBar>("Bar");
  var choice=Get<CheckBox>("Shortcut");bool desktop=choice.IsChecked==true;
  var title=Get<TextBlock>("Headline");var info=Get<TextBlock>("Description");
  busy=true;Warn("");back.IsEnabled=go.IsEnabled=false;
  Get<Grid>("Location").Visibility=choice.Visibility=Get<TextBlock>("Disk").Visibility=Visibility.Collapsed;
  bar.Visibility=Visibility.Visible;bar.Value=0;
  title.Text=Remove?"正在卸载流声音乐":"正在安装流声音乐";info.Text=Root;
  try{
   int last=-1;
   await Task.Run(()=>{
    Action<int> progress=n=>{if(n==last)return;last=n;win.Dispatcher.Invoke(()=>{bar.Value=n;go.Content=n+"%";});};
    if(Remove)Uninstall(progress);else Install(desktop,progress);
   });
   bar.Value=100;finished=true;title.Text=Remove?"卸载完成":"安装完成";
   info.Text=Remove?"本地歌曲和个人设置已保留。":"已添加到开始菜单。\n"+Root;
   go.Content=Remove?"完成":"启动流声音乐";back.Content="关闭";
   if(Remove)back.Visibility=Visibility.Collapsed;
  }catch(Exception e){
   Warn(Explain(e));info.Text=Root;title.Text=Remove?"卸载未完成":"安装未完成";go.Content="重试";
   if(!Remove){Get<Grid>("Location").Visibility=Get<TextBlock>("Disk").Visibility=Visibility.Visible;if(!Exists(Installed))choice.Visibility=Visibility.Visible;}
  }finally{go.IsEnabled=back.IsEnabled=true;busy=false;bar.Visibility=Visibility.Collapsed;}
 }
 static int UI(){
  var app=new Application();
  bool dark=Convert.ToInt32(Registry.GetValue(@"HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize","AppsUseLightTheme",1)??1)==0;
  var x=Read("layout").Replace("@bg",dark?"#202125":"#F5F7FB").Replace("@ink",dark?"#F5F6FA":"#18212F")
   .Replace("@sub",dark?"#B6BFCB":"#505E70").Replace("@line",dark?"#484A50":"#D3D9E0")
   .Replace("@card",dark?"#303237":"#FFFFFF").Replace("@foot",dark?"#55212121":"#77E9EEF5")
   .Replace("@accent",dark?"#72C3FF":"#0067C0").Replace("@on",dark?"#092038":"#FFFFFF")
   .Replace("@warn",dark?"#FFB58C":"#AC3400").Replace("@r",Win11?"5":"0");
  win=(Window)XamlReader.Parse(x);
  win.FontFamily=new FontFamily(Win11?"Segoe UI Variable Text, Microsoft YaHei UI":"Segoe UI, Microsoft YaHei UI");
  win.Title=Remove?"卸载流声音乐":"安装流声音乐";
  win.SourceInitialized+=(s,e)=>SetFrame(new WindowInteropHelper(win).Handle,dark);
  win.Closing+=(s,e)=>e.Cancel=busy;
  using(var stream=Resource("logo")){
   var bmp=new BitmapImage();bmp.BeginInit();bmp.CacheOption=BitmapCacheOption.OnLoad;bmp.StreamSource=stream;bmp.EndInit();
   Get<Image>("Logo").Source=bmp;win.Icon=bmp;
  }
  int i=0;
  foreach(int h in new[]{6,10,17,11,24,37,22,15,28,53,67,44,27,36,56,38,14,22,33,18,10,16,8,5}){
   var strip=new Border{Width=3,Height=h,CornerRadius=new CornerRadius(Win11?2:0),Margin=new Thickness(1.5,0,1.5,0),Background=Get<Button>("Go").Background,Opacity=.16+.61*Math.Sin(i++*Math.PI/23)};
   Get<StackPanel>("Wave").Children.Add(strip);
  }
  Get<Button>("Go").Click+=(s,e)=>Run();Get<Button>("Back").Click+=(s,e)=>win.Close();
  if(Remove){
   Get<TextBlock>("Headline").Text="卸载流声音乐？";
   Get<TextBlock>("Description").Text="将移除程序和快捷方式，保留音乐、登录状态和个人设置。";
   Get<Button>("Go").Content="确认卸载";
   Get<Grid>("Location").Visibility=Get<CheckBox>("Shortcut").Visibility=Visibility.Collapsed;
   Get<TextBlock>("Disk").Text=Root;
  }else{
   if(Exists(Installed)){
    Get<TextBlock>("Headline").Text="更新流声音乐";
    Get<TextBlock>("Description").Text="在原位置更新，保留登录状态、个人设置和本地音乐。";
    Get<Button>("Go").Content="立即更新";
    Get<Grid>("Location").IsEnabled=false;
    Get<CheckBox>("Shortcut").Visibility=Visibility.Collapsed;
   }
   var folder=Get<TextBox>("Folder");folder.TextChanged+=(s,e)=>Refresh();folder.Text=Root;
   Get<Button>("Choose").Click+=(s,e)=>{try{Browse();}catch(Exception ex){Warn(Explain(ex));}};
  }
  return app.Run(win);
 }
 [STAThread] static int Main(string[] args){
  bool quiet=args.Contains("/quiet");
  try{
   Installed=Registered();
   if(Remove){
    Root=Installed;
    if(!Exists(Root))throw new IOException("未找到安装目录。");
    if(string.Equals(Self.Location,Path.Combine(Root,Un),StringComparison.OrdinalIgnoreCase)){
     var copy=Path.Combine(Path.GetTempPath(),"CurrentMusic-Remove-"+Guid.NewGuid().ToString("N")+".exe");
     File.Copy(Self.Location,copy);
     Process.Start(new ProcessStartInfo(copy,quiet?"/quiet":""){WorkingDirectory=Path.GetTempPath(),UseShellExecute=false});
     return 0;
    }
   }else Root=args.FirstOrDefault(a=>a.StartsWith("/dir=",StringComparison.OrdinalIgnoreCase))?.Substring(5)??(Exists(Installed)?Installed:Default);
   using(var mutex=new Mutex(true,@"Local\CurrentMusic.Desktop.Install",out bool first)){
    if(!first)throw new IOException("已有安装或卸载程序正在运行。");
    if(!quiet)return UI();
    if(Remove)Uninstall(_=>{});else Install(!args.Contains("/nodesktop"),_=>{});
    return 0;
   }
  }catch(Exception e){if(!quiet)MessageBox.Show(Explain(e),"流声音乐",MessageBoxButton.OK,MessageBoxImage.Error);return 1;}
 }
}
