using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

namespace Velox;

sealed partial class Browser {
    const string Host="start.velox.invalid";
    const string Home="https://"+Host+"/index.html";
    const string Google="https://www.google.com/";
    static readonly string HomeDir=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"Velox","Start");
    static readonly string Index=Path.Combine(HomeDir,"index.html");
    static readonly string Bundle=Path.Combine(AppContext.BaseDirectory,"backgrounds");
    static readonly string[] Pictures={".jpg",".jpeg",".png",".webp",".gif",".avif",".bmp"};
    static readonly string[] Videos={".mp4",".webm",".m4v"};
    static bool Supported(string path)=>Pictures.Concat(Videos).Contains(Path.GetExtension(path).ToLowerInvariant());
    static string StartUrl=>File.Exists(Index)?Home:Google;

    void Customize(){
        var menu=new ContextMenuStrip();
        menu.Closed+=(_,_)=>menu.Dispose();
        menu.Items.Add("Choose photo or video…",null,(_,_)=>{
            using var dialog=new OpenFileDialog{Title="New tab background",Filter="Photos and videos|"+string.Join(";",Pictures.Concat(Videos).Select(e=>"*"+e))};
            if(dialog.ShowDialog(this)==DialogResult.OK)ApplyBackground(dialog.FileName);
        });
        if(Directory.Exists(Bundle)){
            foreach(var path in Directory.EnumerateFiles(Bundle).Where(Supported).OrderBy(x=>x))
                menu.Items.Add(Path.GetFileName(path),null,(_,_)=>ApplyBackground(path));
        }
        menu.Items.Add("Reset to Google",null,(_,_)=>ApplyBackground(null));
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add("Check for updates",null,(_,_)=>CheckUpdates(true));
        menu.Show(System.Windows.Forms.Cursor.Position);
    }

    async void ApplyBackground(string? path){
        try{
            Directory.CreateDirectory(HomeDir);
            if(path!=null){
                if(!Supported(path))return;
                var name="wall-"+Guid.NewGuid().ToString("N")+Path.GetExtension(path).ToLowerInvariant();
                var file=Path.Combine(HomeDir,name);
                await Task.Run(()=>File.Copy(path,file));
                var element=Videos.Contains(Path.GetExtension(name))
                    ? $"<video muted autoplay playsinline loop src='{name}'></video>"
                    : $"<img alt='' src='{name}'>";
                var html="""
                    <!doctype html><html><head><meta charset="utf-8"><title>Velox</title>
                    <meta name="referrer" content="no-referrer">
                    <meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src 'self'; media-src 'self'; style-src 'unsafe-inline'; form-action https://www.google.com">
                    <style>
                    body{margin:0;background:#101329;color:white;font:20px 'Segoe UI';display:grid;height:100vh;place-items:center}
                    video,img{position:fixed;inset:0;width:100%;height:100%;object-fit:cover;z-index:-1}
                    form{width:min(580px,74vw);padding:36px;text-align:center;background:#0b122a55;backdrop-filter:blur(15px);
                    border-radius:44px;border:1px solid #ffffff70;box-shadow:inset 0 2px 5px #ffffff50,0 15px 48px #0003}
                    h1{margin:0 0 24px;font-weight:500}input{font:inherit;width:92%;border:0;border-radius:36px;padding:14px 20px}
                    </style></head><body>
                    """ + element + """
                    <form action="https://www.google.com/search"><h1>Velox</h1>
                    <input autocomplete="off" name="q" aria-label="Search Google" placeholder="Search Google" required></form></body></html>
                    """;
                await File.WriteAllTextAsync(Index+".tmp",html);
                File.Move(Index+".tmp",Index,true);
            }else File.Delete(Index);
            foreach(TabPage page in tabs.TabPages){
                var core=page.Controls.OfType<WebView2>().FirstOrDefault()?.CoreWebView2;
                if(core?.Source==Home){if(path==null)core.Navigate(Google);else core.Reload();}
            }
            foreach(var file in Directory.EnumerateFiles(HomeDir,"wall-*")){
                if(path==null||!File.ReadAllText(Index).Contains(Path.GetFileName(file))){
                    try{File.Delete(file);}catch(IOException){}
                }
            }
            if(Current?.CoreWebView2?.Source!=StartUrl)Open();
        }catch(Exception e){MessageBox.Show(this,e.Message,"Background unavailable");}
    }

    void SitePermission(WebView2 web,CoreWebView2PermissionRequestedEventArgs e){
        if(e.PermissionKind is not (CoreWebView2PermissionKind.Camera or CoreWebView2PermissionKind.Microphone or CoreWebView2PermissionKind.Geolocation))return;
        e.State=CoreWebView2PermissionState.Deny;
        e.SavesInProfile=false;
        if(web!=Current||!ContainsFocus||!Web(e.Uri)||!Web(web.Source?.AbsoluteUri))return;
        var origin=new Uri(e.Uri).GetLeftPart(UriPartial.Authority);
        if(!origin.StartsWith("https://")||origin!=web.Source!.GetLeftPart(UriPartial.Authority)||web.Source.Host==Host)return;
        var deferral=e.GetDeferral();
        var url=web.Source;
        BeginInvoke(new Action(()=>{
            try{
                if(web==Current&&web.Source==url&&MessageBox.Show(this,$"Allow {origin} to use {e.PermissionKind}?","Velox · Site permission",
                    MessageBoxButtons.YesNo,MessageBoxIcon.Question,MessageBoxDefaultButton.Button2)==DialogResult.Yes&&
                    web==Current&&web.Source==url)e.State=CoreWebView2PermissionState.Allow;
            }finally{deferral.Complete();}
        }));
    }
}
