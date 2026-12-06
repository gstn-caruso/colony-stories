package com.colonystories.application.headless

import com.colonystories.headless.runHeadless
import com.colonystories.persistence.h2.H2SaveRepository
import com.colonystories.persistence.h2.content.H2InitialContent
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val status = runHeadless(args, H2SaveRepository(), H2InitialContent)
    if (status != 0) exitProcess(status)
}
