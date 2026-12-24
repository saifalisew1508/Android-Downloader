using Microsoft.Web.WebView2.WinForms;
using Microsoft.Web.WebView2.Core;
using System.Text.Json;
using System.Reflection;
using System.Net.Http;

namespace Velox;
static class Program {
    [STAThread] static void Main(string[] args) {
        if(args.Contains("--self-test")){
            if(!Browser.NewVersion("v0.33.0",new Version(0,32,0)) || Browser.NewVersion("v0.32.0",new Version(0,32,0,0)) || Browser.NewVersion("v0.34.0-beta",new Version(0,33,0)) ||
                !Browser.Address("hello world").EndsWith("hello%20world") ||
                Browser.Address("javascript:alert(1)").StartsWith("javascript:") ||
                !Browser.Feed.Contains("getBoundingClientRect")) Environment.Exit(1);
            return;
        }
        ApplicationConfiguration.Initialize();
        Application.Run(new Browser());
    }
}

sealed partial class Browser:Form {
    public static readonly string Feed=new StreamReader(Assembly.GetExecutingAssembly().GetManifestResourceStream("feed.js")!).ReadToEnd();
    readonly TabControl tabs=new(){Dock=DockStyle.Fill};
    readonly TextBox input=new(){Dock=DockStyle.Fill,PlaceholderText="Search or enter address",Font=new Font("Segoe UI",12)};
    readonly ProgressBar loading=new(){Dock=DockStyle.Top,Height=3};
    readonly string profile=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"Velox","Profile");
    WebView2? Current=>tabs.SelectedTab?.Controls.OfType<WebView2>().FirstOrDefault();
    public Browser(){
        Text="Velox";Width=1200;Height=820;MinimumSize=new Size(880,480);
        BackColor=Color.FromArgb(27,28,44);Font=new Font("Segoe UI",10);
        var bar=new TableLayoutPanel{Dock=DockStyle.Top,Height=52,ColumnCount=10,RowCount=1,Padding=new Padding(6)};
        void Add(string name,Action click,int width=48){
            bar.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,width));
            var button=new Button{Text=name,Dock=DockStyle.Fill,FlatStyle=FlatStyle.Flat,ForeColor=Color.White,BackColor=Color.FromArgb(58,57,86)};
            button.FlatAppearance.BorderSize=0;
            button.Click+=(_,_)=>click();bar.Controls.Add(button);
        }
        Add("←",()=>Current?.GoBack());Add("→",()=>Current?.GoForward());Add("↻",()=>Current?.Reload());
        bar.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,100));bar.Controls.Add(input);
        Add("Go",Go);Add("+",()=>Open());Add("×",CloseTab);
        Add("↓ Media",Media,102);Add("Downloads",()=>Current?.CoreWebView2?.OpenDefaultDownloadDialog(),120);
        Add("Customize",Customize,116);
        input.KeyDown+=(_,e)=>{if(e.KeyCode==Keys.Enter){e.SuppressKeyPress=true;Go();}};
        input.GotFocus+=(_,_)=>input.SelectAll();
        tabs.SelectedIndexChanged+=(_,_)=>{input.Text=Current?.Source?.AbsoluteUri==Home?"":Current?.Source?.AbsoluteUri??"";loading.Value=0;};
        Controls.Add(tabs);Controls.Add(loading);Controls.Add(bar);
        Shown+=(_,_)=>{Open();CheckUpdates(false);};
    }
    internal static bool Web(string? s)=>Uri.TryCreate(s,UriKind.Absolute,out var u)&&
        (u.Scheme=="http"||u.Scheme=="https")&&u.UserInfo.Length==0;
    internal static string Address(string text){
        var s=text.Trim();
        if(Web(s))return s;
        if(s.Contains('.')&&!s.Any(char.IsWhiteSpace)&&Web("https://"+s))return "https://"+s;
        return "https://www.google.com/search?q="+Uri.EscapeDataString(s);
    }
    void Go(){if(Current?.CoreWebView2 is {} core && input.Text.Trim().Length>0)core.Navigate(Address(input.Text));}
    void CloseTab(){
        if(tabs.SelectedTab is {} p){tabs.TabPages.Remove(p);p.Dispose();}
        if(tabs.TabCount==0)Open();
    }
    protected override bool ProcessCmdKey(ref Message msg,Keys key){
        switch(key){
            case Keys.Control|Keys.T:Open();return true;
            case Keys.Control|Keys.W:CloseTab();return true;
            case Keys.Control|Keys.L:input.Focus();input.SelectAll();return true;
            case Keys.Control|Keys.J:Current?.CoreWebView2?.OpenDefaultDownloadDialog();return true;
        }
        return base.ProcessCmdKey(ref msg,key);
    }
    async void Open(string? url=null){
        var page=new TabPage("New tab");
        var web=new WebView2{Dock=DockStyle.Fill,CreationProperties=new CoreWebView2CreationProperties{UserDataFolder=profile}};
        page.Controls.Add(web);tabs.TabPages.Add(page);tabs.SelectedTab=page;
        try{
            await web.EnsureCoreWebView2Async();
            if(web.IsDisposed)return;
            var core=web.CoreWebView2;
            Directory.CreateDirectory(HomeDir);
            core.SetVirtualHostNameToFolderMapping(Host,HomeDir,CoreWebView2HostResourceAccessKind.Deny);
            core.PermissionRequested+=(_,e)=>SitePermission(web,e);
            core.NewWindowRequested+=(_,e)=>{e.Handled=true;if(e.IsUserInitiated&&Web(e.Uri))Open(e.Uri);};
            core.DocumentTitleChanged+=(_,_)=>{var title=core.DocumentTitle;page.Text=title.Length>25?title[..24]+"…":title;};
            core.SourceChanged+=(_,_)=>{if(web==Current)input.Text=core.Source==Home?"":core.Source;};
            core.NavigationStarting+=(_,_)=>{if(web==Current)loading.Value=20;};
            core.ContentLoading+=(_,_)=>{if(web==Current)loading.Value=65;};
            core.NavigationCompleted+=(_,_)=>{if(web==Current)loading.Value=0;};
            core.Navigate(url??StartUrl);
        }catch(Exception ex){if(!web.IsDisposed)MessageBox.Show(this,"Check Microsoft Edge WebView2 Runtime.\n"+ex.Message,"Velox");}
    }
    async void Media(){
        if(Current?.CoreWebView2 is not {} core)return;
        try{
            var source=core.Source;
            var json=await core.ExecuteScriptAsync("(()=>{const browser=undefined;return "+Feed.Trim()+"})()");
            if(Current?.CoreWebView2!=core||source!=core.Source)return;
            using var doc=JsonDocument.Parse(json);
            using var menu=new ContextMenuStrip();
            foreach(var row in doc.RootElement.GetProperty("media").EnumerateArray().Take(5)){
                var url=row.GetProperty("url").GetString();
                if(!Web(url))continue;
                int slot=row.GetProperty("slot").GetInt32();
                var title=slot==0?"Now playing":slot<0?"Previous "+(-slot):"Next "+slot;
                var link=new Uri(url!);
                menu.Items.Add(title+" · "+link.Host,null,async (_,_)=>{
                    if(Current?.CoreWebView2!=core||source!=core.Source)return;
                    if(MessageBox.Show(this,"Request file from "+link.Host+"?","Velox",MessageBoxButtons.OKCancel)!=DialogResult.OK)return;
                    try{
                        using var client=new HttpClient();
                        using var reply=await client.GetAsync(link,HttpCompletionOption.ResponseHeadersRead);
                        reply.EnsureSuccessStatusCode();
                        var suffix=reply.Content.Headers.ContentType?.MediaType switch {
                            "video/mp4"=>".mp4","video/webm"=>".webm","video/quicktime"=>".mov",_=>""
                        };
                        if(suffix.Length==0||reply.StatusCode!=System.Net.HttpStatusCode.OK){
                            MessageBox.Show("This source is not a complete supported video file. Use the site's download option.");return;
                        }
                        using var picker=new SaveFileDialog{FileName="Velox-"+DateTime.Now.ToString("yyyyMMdd-HHmmss")+suffix,Filter="Video|*"+suffix};
                        if(picker.ShowDialog(this)!=DialogResult.OK)return;
                        var temp=picker.FileName+"."+Guid.NewGuid()+".part";
                        try{
                            Text="Velox · Saving video…";
                            await using(var output=new FileStream(temp,FileMode.CreateNew,FileAccess.Write,FileShare.None,81920,true)){
                                await reply.Content.CopyToAsync(output);
                                if(output.Length==0 || (reply.Content.Headers.ContentLength is long size && output.Length!=size))throw new IOException("Incomplete video");
                            }
                            File.Move(temp,picker.FileName,true);
                            MessageBox.Show("Saved to "+picker.FileName);
                        }finally{Text="Velox";if(File.Exists(temp))File.Delete(temp);}
                    }catch(Exception ex){MessageBox.Show("Video could not be saved. "+ex.Message);}
                });
            }
            if(menu.Items.Count==0){MessageBox.Show(this,"No direct video file exposed. Play a video or use the site's download option.","Velox");return;}
            var wait=new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
            menu.Closed+=(_,_)=>wait.TrySetResult(true);
            menu.Show(System.Windows.Forms.Cursor.Position);await wait.Task;
        }catch(Exception){if(!IsDisposed)MessageBox.Show(this,"Cannot read media on this page.","Velox");}
    }
}
