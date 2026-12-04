# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 D.Koch – Pagurus OS
"""Alter Modulname (bis Cloud 1.37). Bestehende Installationen starten noch `uvicorn hermit_cloud:app`
(systemd-Dienst aus install.sh, eigene Skripte) – das zeigt auf dasselbe Modul pagurus_cloud."""
import sys
import pagurus_cloud

sys.modules[__name__] = pagurus_cloud
