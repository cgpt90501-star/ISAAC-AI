
    // -----------------------------------------------------
    // DISCOVER ALL INSTALLED LAUNCHER APPS
    // -----------------------------------------------------

    val installedApps = remember(context) {

        val pm = context.packageManager

        val launcherIntent =
            Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }

        @Suppress("DEPRECATION")
        pm.queryIntentActivities(
            launcherIntent,
            PackageManager.MATCH_DEFAULT_ONLY
        )
            .mapNotNull { resolveInfo ->

                val activityInfo =
                    resolveInfo.activityInfo
                        ?: return@mapNotNull null

                val packageName =
                    activityInfo.packageName

                try {

                    InstalledApp(
                        packageName = packageName,
                        label = resolveInfo.loadLabel(pm).toString(),
                        icon = resolveInfo.loadIcon(pm)
                    )

                } catch (_: Exception) {

                    null
                }
            }
            .distinctBy {
                it.packageName
            }
            .sortedBy {
                it.label.lowercase(Locale.getDefault())
            }
    }

    // Assign the installed-app opener after the app list exists.
    installedAppOpener = { appName ->

        val match = installedApps.firstOrNull {
            it.label.equals(
                appName,
                ignoreCase = true
            ) || it.label.contains(
                appName,
                ignoreCase = true
            )
        }

        if (match == null) {

            reply(
                "I could not find an installed app named '$appName'."
            )

            false

        } else {

            openExternalApp(
                match.packageName,
                match.label
            )
        }
    }
