@echo off
rem Baut Pagurus-Werkzeug.exe (USB-Flasher + Netzwerk-Updater + WLAN-Flasher in einer Datei) mit PyInstaller.
rem Voraussetzung: Python 3 fuer Windows (python.org, Haken "Add python.exe to PATH").
rem Doppelklick genuegt. Die EXE landet im Hauptordner (neben Pagurus-Werkzeug.pyw).
setlocal
cd /d "%~dp0\.."
set PY=python
where python >nul 2>nul || set PY=py
%PY% --version >nul 2>nul || goto nopy
echo Installiere/aktualisiere PyInstaller ...
%PY% -m pip install --upgrade pyinstaller || goto err
echo Baue Pagurus-Werkzeug.exe ...
%PY% -m PyInstaller --noconfirm --clean --onefile --windowed --name Pagurus-Werkzeug ^
  --icon "%cd%\tools\web\pagurus.ico" ^
  --add-data "%cd%\tools\web;web" ^
  --paths "%cd%\tools" ^
  --hidden-import pagurus_scanner --hidden-import pagurus_flash --hidden-import pagurus_flash_gui ^
  --distpath . --workpath build\pyi --specpath build\pyi ^
  tools\pagurus_werkzeug.py || goto err
rmdir /s /q build
echo.
echo Fertig: %cd%\Pagurus-Werkzeug.exe
echo Start per Doppelklick, Oberflaeche oeffnet sich im Browser (Chrome/Edge). Beenden ueber den Knopf oben rechts.
echo Firewall-Abfrage beim ersten Start: "Private Netzwerke" zulassen (Port 8270, fuer Updates ueber den PC).
pause
exit /b 0
:nopy
echo Python nicht gefunden. Python 3 von python.org installieren, Haken "Add python.exe to PATH" setzen.
pause
exit /b 1
:err
echo.
echo Fehler beim Bauen - siehe Meldungen oben.
pause
exit /b 1
