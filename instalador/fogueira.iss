; Instalador da Fogueira (Inno Setup 6). Montado pelo GitHub Actions.
#ifndef Versao
  #define Versao "0.0"
#endif

[Setup]
AppId={{6F0B8E2A-5C1D-4E7B-9A3F-F06E1A000001}
AppName=Fogueira
AppVersion={#Versao}
AppVerName=Fogueira {#Versao}
AppPublisher=Werneckin
AppPublisherURL=https://github.com/Werneckin/mine-server
DefaultDirName={localappdata}\Programs\Fogueira
DefaultGroupName=Fogueira
DisableProgramGroupPage=yes
DisableDirPage=yes
PrivilegesRequired=lowest
OutputDir=..\saida
OutputBaseFilename=Fogueira-Instalador
SetupIconFile=..\fogueira.ico
UninstallDisplayIcon={app}\Fogueira.exe
UninstallDisplayName=Fogueira
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern dark
WizardImageFile=..\arte\lateral-1x.bmp,..\arte\lateral-2x.bmp
WizardSmallImageFile=..\arte\pequena-1x.bmp,..\arte\pequena-2x.bmp
WizardImageStretch=yes
DisableWelcomePage=no
CloseApplications=yes
RestartApplications=no

[Languages]
Name: "pt"; MessagesFile: "compiler:Languages\BrazilianPortuguese.isl"

[Tasks]
Name: "atalho"; Description: "Criar atalho na área de trabalho"; GroupDescription: "Atalhos:"

[Files]
Source: "..\dist\Fogueira\*"; DestDir: "{app}"; Flags: recursesubdirs createallsubdirs ignoreversion

[Icons]
Name: "{autoprograms}\Fogueira"; Filename: "{app}\Fogueira.exe"
Name: "{autodesktop}\Fogueira"; Filename: "{app}\Fogueira.exe"; Tasks: atalho

[Run]
Filename: "{app}\Fogueira.exe"; Description: "Abrir a Fogueira agora"; Flags: nowait postinstall skipifsilent
