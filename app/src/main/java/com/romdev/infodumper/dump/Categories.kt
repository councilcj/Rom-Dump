package com.romdev.infodumper.dump

object Categories {
    val all: List<DumpCategory> =
        buildCategories + hardwareCategories + networkCategories + rootCategories + piiCategories

    fun bySection(s: Section) = all.filter { it.section == s }
}
