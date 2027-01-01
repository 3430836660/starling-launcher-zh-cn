"""Wire ordinary icon starts only. Keep restart, share and the stock recovery route."""
def attach(folder, package):
    launcher = folder / "LauncherActivity.smali"
    activity = folder / "StarlingActivity.smali"
    src = launcher.read_text(encoding="utf8")
    stock = f"    invoke-static {{p0}}, L{package}/StartupRecovery;->interrupted(Landroid/content/Context;)Z"
    base = ".super Landroid/app/Activity;"
    if src.count(stock) != 1 or src.count(base) != 1 or ":cond_52\n" + stock not in src:
        raise ValueError("Unexpected launcher recovery flow")
    # The shared game folder is selected by the APK's own storage code.
    home = f"""
    invoke-static {{p0}}, L{package}/StarlingActivity;->sharedFolder(Landroid/content/Context;)Ljava/lang/String;
    move-result-object v0
    invoke-virtual {{p0}}, Landroid/app/Activity;->getFilesDir()Ljava/io/File;
    move-result-object v1
    invoke-static {{v1, v0}}, L{package}/GameFolder;->choose(Ljava/io/File;Ljava/lang/String;)L{package}/GameFolder;
    move-result-object v0
    invoke-virtual {{v0}}, L{package}/GameFolder;->root()Ljava/io/File;
    move-result-object v0
"""
    src = src.replace(base, base + f"\n.implements L{package}/CrashRecovery$Route;")
    src = src.replace(stock, home + f"""
    invoke-static {{p0, v0}}, L{package}/CrashRecovery;->enter(Landroid/app/Activity;Ljava/io/File;)V
    :goto_70
    return-void
.end method

.method public finishRecovery(Z)V
    .registers 5
    if-eqz p1, :original_recovery
    invoke-static {{p0}}, L{package}/StartupRecovery;->offered(Landroid/content/Context;)V
    invoke-direct {{p0}}, L{package}/LauncherActivity;->play()V
    return-void
    :original_recovery
""" + stock)
    launcher.write_text(src, encoding="utf8")
    src = activity.read_text(encoding="utf8")
    begin = f"    invoke-static {{p0}}, L{package}/StartupRecovery;->begin(Landroid/content/Context;)V"
    if src.count(begin) != 1:
        raise ValueError("Unexpected game startup")
    src = src.replace(begin, home + f"""
    invoke-static {{p0, v0}}, L{package}/CrashRecovery;->record(Landroid/app/Activity;Ljava/io/File;)V
""" + begin)
    activity.write_text(src, encoding="utf8")
