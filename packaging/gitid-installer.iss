; GitID Desktop Inno Setup Installer Script
; Enforces Windows 10/11 (x64) minimum version (explicitly excludes Windows 7 / 8)
; Includes dual-mode uninstall options: KEEP_LOCAL_DATA vs PURGE_ALL_DATA

#ifndef AppVersion
  #define AppVersion "1.0.0"
#endif
#ifndef AppSourceDir
  #define AppSourceDir "..\gitid-ui\target\dist\windows\GitID Desktop"
#endif
#ifndef OutputDir
  #define OutputDir "..\gitid-ui\target\dist\windows"
#endif

[Setup]
AppId={{8D6B4A2E-1C94-4F0E-9C3E-71A5F9C04E22}
AppName=GitID Desktop
AppVersion={#AppVersion}
AppPublisher=Suncall (日出来电)
AppPublisherURL=https://suncall.net
AppSupportURL=https://suncall.net
DefaultDirName={autopf}\GitID Desktop
DefaultGroupName=GitID Desktop
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0
OutputDir={#OutputDir}
OutputBaseFilename=GitID-Desktop-{#AppVersion}-Win10-11-Setup
SetupIconFile=icons\gitid.ico
Compression=lzma2
SolidCompression=yes
WizardStyle=modern
PrivilegesRequired=lowest

[Languages]
Name: "chinesesimplified"; MessagesFile: "compiler:Languages\ChineseSimplified.isl"

[Tasks]
Name: "desktopicon"; Description: "创建桌面快捷方式"; GroupDescription: "附加任务:"

[Files]
Source: "{#AppSourceDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{group}\GitID Desktop"; Filename: "{app}\GitID Desktop.exe"
Name: "{autodesktop}\GitID Desktop"; Filename: "{app}\GitID Desktop.exe"; Tasks: desktopicon

[Run]
Filename: "{app}\GitID Desktop.exe"; Description: "立即启动 GitID Desktop"; Flags: nowait postinstall skipifsilent

[Code]
var
  PurgeDataOnUninstall: Boolean;

function InitializeUninstall(): Boolean;
var
  Choice: Integer;
begin
  PurgeDataOnUninstall := False;
  Choice := MsgBox(
    '请选择卸载模式：' + #13#10 + #13#10 +
    '• 点击「是(Y)」：仅卸载程序本体，保留账号元数据、配置快照与本地绑定（重装即可恢复）' + #13#10 +
    '• 点击「否(N)」：彻底卸载并一并清除 %APPDATA%\GitID 本地数据目录',
    mbConfirmation, MB_YESNOCANCEL);
  if Choice = IDCANCEL then
  begin
    Result := False;
  end
  else
  begin
    PurgeDataOnUninstall := (Choice = IDNO);
    Result := True;
  end;
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
var
  DataDir: String;
begin
  if (CurUninstallStep = usPostUninstall) and PurgeDataOnUninstall then
  begin
    DataDir := ExpandConstant('{userappdata}\GitID');
    if DirExists(DataDir) then
    begin
      DelTree(DataDir, True, True, True);
    end;
  end;
end;
