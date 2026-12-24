[Setup]
AppId=VeloxBrowser.SaifAli
AppName=Velox
AppPublisher=SAIF ALI
AppVersion={#BuildVersion}
DefaultDirName={localappdata}\Programs\Velox
DefaultGroupName=Velox
PrivilegesRequired=lowest
MinVersion=10.0
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
UninstallDisplayIcon={app}\Velox.exe
WizardStyle=modern
OutputDir=..
OutputBaseFilename=Velox-{#BuildVersion}-windows-x64-setup
Compression=lzma2/fast
SolidCompression=yes
CloseApplications=yes

[Tasks]
Name: desktopicon; Description: "Create a desktop shortcut"; Flags: unchecked

[Files]
Source: "..\portable\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{userprograms}\Velox"; Filename: "{app}\Velox.exe"
Name: "{userdesktop}\Velox"; Filename: "{app}\Velox.exe"; Tasks: desktopicon

[Run]
Filename: "{app}\Velox.exe"; Description: "Launch Velox"; Flags: nowait postinstall skipifsilent
