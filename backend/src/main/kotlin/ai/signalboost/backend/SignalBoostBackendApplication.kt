package ai.signalboost.backend

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

@SpringBootApplication
class SignalBoostBackendApplication

fun main(args: Array<String>) {
    runApplication<SignalBoostBackendApplication>(*args)
}
