package br.com.setor343.app

/** Lógica pura (testável sem Android). */
class Counter(start: Int = 0) {
    var value: Int = start
        private set

    fun increment(): Int { value += 1; return value }
    fun reset() { value = 0 }
    fun label(): String = if (value == 1) "1 toque" else "$value toques"
}
