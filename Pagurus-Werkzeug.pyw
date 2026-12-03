# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 D.Koch – Pagurus OS
# Doppelklick startet das Pagurus Werkzeug (USB-Flasher + Netzwerk-Updater) im Browser, ohne Konsolenfenster.
import pathlib, sys
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "tools"))
import pagurus_werkzeug
pagurus_werkzeug.main()
