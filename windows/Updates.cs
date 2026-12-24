using System.Text.Json;
using System.Diagnostics;
using System.Security.Cryptography;

namespace Velox;

sealed partial class Browser {
    const string Api="https://api.github.com/repos/saifalisew1508/Velox/releases/latest";
    bool checkingUpdates;
    static readonly Version Installed=typeof(Browser).Assembly.GetName().Version!;
    internal static bool NewVersion(string tag,Version installed){
        return tag.StartsWith('v') && Version.TryParse(tag[1..],out var version) &&
            version.Build>=0 && version.Revision<0 && tag=="v"+version && version>installed;
    }
    async void CheckUpdates(bool manual){
        if(checkingUpdates)return;
        checkingUpdates=true;
        var original=Text;
        var prompted=false;
        var dir=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"Velox","Updates");
        string? pending=null;
        try{
            if(manual)Text="Velox · Checking for updates…";
            using var http=new HttpClient{Timeout=TimeSpan.FromMinutes(5)};
            http.DefaultRequestHeaders.UserAgent.ParseAdd("Velox-Windows/"+Installed.ToString(3));
            using var json=JsonDocument.Parse(await http.GetStringAsync(Api));
            var root=json.RootElement;
            var tag=root.GetProperty("tag_name").GetString()!;
            if(root.GetProperty("draft").GetBoolean()||root.GetProperty("prerelease").GetBoolean()||!NewVersion(tag,Installed)){
                if(manual&&!IsDisposed)MessageBox.Show(this,"Velox "+Installed.ToString(3)+" is up to date.");
                return;
            }
            var file=$"Velox-{tag[1..]}-windows-x64-setup.exe";
            var item=root.GetProperty("assets").EnumerateArray().Single(a=>a.GetProperty("name").GetString()==file);
            var url=$"https://github.com/saifalisew1508/Velox/releases/download/{tag}/{file}";
            var digest=item.GetProperty("digest").GetString();
            var size=item.GetProperty("size").GetInt64();
            if(item.GetProperty("browser_download_url").GetString()!=url || digest?.Length!=71 || size<=0 || size>536870912)
                throw new InvalidDataException();
            if(IsDisposed||MessageBox.Show(this,$"Velox {tag} is available. Download the Windows installer ({size/1048576} MB)?",
                "Update Velox",MessageBoxButtons.YesNo)!=DialogResult.Yes)return;
            prompted=true;
            Directory.CreateDirectory(dir);
            pending=Path.Combine(dir,Guid.NewGuid()+".part");
            using var response=await http.GetAsync(url,HttpCompletionOption.ResponseHeadersRead);
            response.EnsureSuccessStatusCode();
            if(response.RequestMessage?.RequestUri?.Scheme!="https")throw new InvalidDataException();
            using var hash=IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
            await using(var src=await response.Content.ReadAsStreamAsync())
            await using(var dest=new FileStream(pending,FileMode.CreateNew,FileAccess.Write,FileShare.None,65536,true)){
                var data=new byte[65536];
                long received=0;
                using var timer=new CancellationTokenSource(TimeSpan.FromMinutes(10));
                int count;
                while((count=await src.ReadAsync(data.AsMemory(),timer.Token))>0){
                    received+=count;
                    if(received>size||IsDisposed)throw new InvalidDataException();
                    hash.AppendData(data,0,count);
                    await dest.WriteAsync(data.AsMemory(0,count),timer.Token);
                    Text=$"Velox · Downloading update {100*received/size}%";
                }
                if(received!=size||!string.Equals("sha256:"+Convert.ToHexString(hash.GetHashAndReset()),digest,StringComparison.OrdinalIgnoreCase))
                    throw new InvalidDataException();
            }
            if(IsDisposed||MessageBox.Show(this,"Download verified. Close Velox and open Setup? Portable users will get an installed copy.",
                "Install "+tag,MessageBoxButtons.YesNo)!=DialogResult.Yes)return;
            var installer=Path.Combine(dir,file);
            File.Move(pending,installer,true);
            Process.Start(new ProcessStartInfo(installer){UseShellExecute=true});
            Close();
        }catch(Exception){
            if(!IsDisposed&&(manual||prompted))MessageBox.Show(this,"Unable to retrieve or verify the update. Try again later.","Velox");
        }finally{
            if(pending!=null)try{File.Delete(pending);}catch(IOException){}
            checkingUpdates=false;
            if(!IsDisposed)Text=original;
        }
    }
}
