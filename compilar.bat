@echo off
chcp 65001 >nul
cd /d "%~dp0"
echo Compilando o Mine Server...
if not exist lib\flatlaf-3.8.jar (
  echo Baixando o FlatLaf - visual moderno...
  mkdir lib 2>nul
  curl -L -o lib\flatlaf-3.8.jar https://repo1.maven.org/maven2/com/formdev/flatlaf/3.8/flatlaf-3.8.jar
)
if exist build rmdir /s /q build
javac -encoding UTF-8 -d build MineServer.java || goto erro
> manifest.txt echo Main-Class: MineServer
>> manifest.txt echo Class-Path: lib/flatlaf-3.8.jar
jar cfm MineServer.jar manifest.txt -C build . || goto erro
del manifest.txt
rmdir /s /q build
echo.
echo Pronto! Abra o MineServer.jar (ou rode iniciar.bat).
pause
exit /b 0
:erro
echo.
echo Deu erro na compilacao. Confira se o JDK 17 ou mais novo esta instalado (javac -version).
pause
exit /b 1
