package app.metro.launcher.data.apps

import app.metro.core.apps.AppEntryComparator as CoreComparator
import app.metro.core.apps.applyPackageChange as coreApplyPackageChange
import app.metro.launcher.core.AppEntry

val AppEntryComparator: Comparator<AppEntry> = CoreComparator

fun applyPackageChange(current: List<AppEntry>, pkg: String, fresh: List<AppEntry>): List<AppEntry> =
    coreApplyPackageChange(current, pkg, fresh)
