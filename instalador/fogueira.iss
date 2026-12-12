; Instalador da Fogueira (Inno Setup 6). Montado pelo GitHub Actions.
#ifndef Versao
  #define Versao "0.0"
#endif

[Setup]
AppId={{6F0B8E2A-5C1D-4E7B-9A3F-F06E1A000001}
AppName=Fogueira
AppVersion={#Versao}
AppVerName=Fogueira {#Versao}
AppPublisher=Vckneck Inc.
AppCopyright=© 2026 Vckneck Inc. Todos os direitos reservados.
VersionInfoCompany=Vckneck Inc.
VersionInfoCopyright=© 2026 Vckneck Inc. Todos os direitos reservados.
VersionInfoVersion={#Versao}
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

Source: "LEIA-ME.txt"; DestDir: "{app}"; Flags: ignoreversion

[Icons]
Name: "{autoprograms}\Fogueira"; Filename: "{app}\Fogueira.exe"
Name: "{autodesktop}\Fogueira"; Filename: "{app}\Fogueira.exe"; Tasks: atalho

[Run]
Filename: "{app}\Fogueira.exe"; Description: "Abrir a Fogueira agora"; Flags: nowait postinstall skipifsilent
Filename: "{app}\LEIA-ME.txt"; Description: "Abrir o LEIA-ME (como usar)"; Flags: postinstall shellexec skipifsilent nowait unchecked

[Messages]
; "a Fogueira" no feminino (o texto padrão diz "o [name]").
WelcomeLabel1=Bem-vindo ao instalador da Fogueira
WelcomeLabel2=Este assistente vai instalar a Fogueira {#Versao} no seu computador.%n%nA instalação leva só alguns segundos.%n%n© 2026 Vckneck Inc. Todos os direitos reservados.
SelectTasksLabel2=Escolha se quer um atalho na área de trabalho e clique em Avançar.
ReadyLabel1=Tudo pronto para instalar a Fogueira no seu computador.
PreparingDesc=Preparando para instalar a Fogueira no seu computador.
InstallingLabel=Espere um pouquinho enquanto a Fogueira é instalada.
FinishedHeadingLabel=A Fogueira está instalada!
FinishedLabelNoIcons=A Fogueira foi instalada no seu computador.
FinishedLabel=A Fogueira foi instalada no seu computador. Você pode abrir pelo atalho no Menu Iniciar ou na área de trabalho.
ConfirmUninstall=Quer mesmo remover a Fogueira? Seus servidores, mundos e backups não são apagados.
UninstalledAll=A Fogueira foi removida do seu computador.
