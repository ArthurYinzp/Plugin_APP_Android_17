package com.zpyin.tools.plugin.axiom.engine

import kotlin.math.PI

/** value in SI = value × [factor] + [offset] (the offset is only used by temperatures). */
class Unit(val symbol: String, val name: String, val factor: Double, val offset: Double = 0.0) {
    fun toSi(v: Double) = v * factor + offset
    fun fromSi(si: Double) = (si - offset) / factor
}

class Category(val name: String, val units: List<Unit>)

object Units {
    private fun u(symbol: String, name: String, factor: Double, offset: Double = 0.0) = Unit(symbol, name, factor, offset)

    val categories: List<Category> = listOf(
        Category("Length", listOf(
            u("m", "metre", 1.0), u("km", "kilometre", 1e3), u("cm", "centimetre", 1e-2), u("mm", "millimetre", 1e-3),
            u("µm", "micrometre", 1e-6), u("nm", "nanometre", 1e-9), u("Å", "ångström", 1e-10), u("in", "inch", 0.0254),
            u("ft", "foot", 0.3048), u("yd", "yard", 0.9144), u("mi", "mile", 1609.344), u("nmi", "nautical mile", 1852.0),
            u("au", "astronomical unit", 1.495978707e11), u("ly", "light-year", 9.4607304725808e15), u("pc", "parsec", 3.0856775814913673e16),
        )),
        Category("Area", listOf(
            u("m²", "square metre", 1.0), u("km²", "square kilometre", 1e6), u("cm²", "square centimetre", 1e-4),
            u("mm²", "square millimetre", 1e-6), u("ha", "hectare", 1e4), u("a", "are", 100.0), u("acre", "acre", 4046.8564224),
            u("ft²", "square foot", 0.09290304), u("in²", "square inch", 6.4516e-4), u("yd²", "square yard", 0.83612736),
            u("mi²", "square mile", 2589988.110336),
        )),
        Category("Volume", listOf(
            u("m³", "cubic metre", 1.0), u("L", "litre", 1e-3), u("mL", "millilitre", 1e-6), u("cm³", "cubic centimetre", 1e-6),
            u("gal", "US gallon", 3.785411784e-3), u("gal UK", "imperial gallon", 4.54609e-3), u("qt", "US quart", 9.46352946e-4),
            u("pt", "US pint", 4.73176473e-4), u("fl oz", "US fluid ounce", 2.95735295625e-5), u("ft³", "cubic foot", 0.028316846592),
            u("in³", "cubic inch", 1.6387064e-5), u("bbl", "oil barrel", 0.158987294928),
        )),
        Category("Mass", listOf(
            u("kg", "kilogram", 1.0), u("g", "gram", 1e-3), u("mg", "milligram", 1e-6), u("t", "tonne", 1e3),
            u("lb", "pound", 0.45359237), u("oz", "ounce", 0.028349523125), u("st", "stone", 6.35029318), u("ct", "carat", 2e-4),
            u("sh tn", "short ton", 907.18474), u("long tn", "long ton", 1016.0469088), u("u", "atomic mass unit", 1.66053906892e-27),
        )),
        Category("Time", listOf(
            u("s", "second", 1.0), u("ms", "millisecond", 1e-3), u("µs", "microsecond", 1e-6), u("ns", "nanosecond", 1e-9),
            u("min", "minute", 60.0), u("h", "hour", 3600.0), u("d", "day", 86400.0), u("wk", "week", 604800.0),
            u("yr", "year (365 d)", 31536000.0), u("a", "Julian year", 31557600.0),
        )),
        Category("Speed", listOf(
            u("m/s", "metre per second", 1.0), u("km/h", "kilometre per hour", 1 / 3.6), u("mph", "mile per hour", 0.44704),
            u("kn", "knot", 1852.0 / 3600), u("ft/s", "foot per second", 0.3048), u("c", "speed of light", 299792458.0),
        )),
        Category("Pressure", listOf(
            u("Pa", "pascal", 1.0), u("kPa", "kilopascal", 1e3), u("MPa", "megapascal", 1e6), u("bar", "bar", 1e5),
            u("mbar", "millibar", 100.0), u("atm", "standard atmosphere", 101325.0), u("Torr", "torr", 101325.0 / 760),
            u("mmHg", "millimetre of mercury", 133.322387415), u("inHg", "inch of mercury", 3386.389), u("psi", "pound per square inch", 6894.757293168),
        )),
        Category("Energy", listOf(
            u("J", "joule", 1.0), u("kJ", "kilojoule", 1e3), u("MJ", "megajoule", 1e6), u("cal", "calorie", 4.184),
            u("kcal", "kilocalorie", 4184.0), u("Wh", "watt-hour", 3600.0), u("kWh", "kilowatt-hour", 3.6e6),
            u("eV", "electronvolt", 1.602176634e-19), u("BTU", "British thermal unit", 1055.05585262),
            u("ft·lbf", "foot-pound", 1.3558179483314004), u("erg", "erg", 1e-7),
        )),
        Category("Power", listOf(
            u("W", "watt", 1.0), u("kW", "kilowatt", 1e3), u("MW", "megawatt", 1e6), u("hp", "horsepower", 745.69987158227022),
            u("PS", "metric horsepower", 735.49875), u("BTU/h", "BTU per hour", 0.29307107017), u("erg/s", "erg per second", 1e-7),
        )),
        Category("Temperature", listOf(
            u("°C", "degree Celsius", 1.0, 273.15), u("K", "kelvin", 1.0), u("°F", "degree Fahrenheit", 5.0 / 9, 273.15 - 32 * 5.0 / 9),
            u("°R", "degree Rankine", 5.0 / 9),
        )),
        Category("Angle", listOf(
            u("°", "degree", PI / 180), u("rad", "radian", 1.0), u("grad", "gradian", PI / 200), u("′", "arcminute", PI / 10800),
            u("″", "arcsecond", PI / 648000), u("turn", "turn", 2 * PI),
        )),
        Category("Data", listOf(
            u("B", "byte", 8.0), u("bit", "bit", 1.0), u("kB", "kilobyte", 8e3), u("MB", "megabyte", 8e6), u("GB", "gigabyte", 8e9),
            u("TB", "terabyte", 8e12), u("KiB", "kibibyte", 8.0 * 1024), u("MiB", "mebibyte", 8.0 * 1024 * 1024),
            u("GiB", "gibibyte", 8.0 * 1024 * 1024 * 1024), u("TiB", "tebibyte", 8.0 * 1024 * 1024 * 1024 * 1024),
        )),
    )

    fun convert(v: Double, from: Unit, to: Unit) = show(from.toSi(v), to)

    /** [si] in unit [to]; the 273.15 taken off again leaves noise where the answer is 0 (32 °F in °C). */
    fun show(si: Double, to: Unit): Double {
        val v = to.fromSi(si)
        return if (to in temperatures && kotlin.math.abs(v) < 1e-11) 0.0 else v
    }

    private val temperatures by lazy { categories.first { it.name == "Temperature" }.units.toSet() }
}

class Constant(val symbol: String, val name: String, val value: Double, val unit: String, val group: String, val exact: Boolean = false)

/** CODATA 2022 recommended values (exact ones are exact by the 2019 SI definition). */
object Constants {
    private const val U = "Universal"
    private const val EM = "Electromagnetic"
    private const val AN = "Atomic & nuclear"
    private const val PC = "Physico-chemical"
    private const val AD = "Adopted"

    val groups = listOf(U, EM, AN, PC, AD)

    val all: List<Constant> = listOf(
        Constant("c", "speed of light in vacuum", 299792458.0, "m s⁻¹", U, exact = true),
        Constant("μ₀", "magnetic constant", 1.25663706127e-6, "N A⁻²", U),
        Constant("ε₀", "electric constant", 8.8541878188e-12, "F m⁻¹", U),
        Constant("Z₀", "impedance of vacuum", 376.730313412, "Ω", U),
        Constant("G", "Newtonian constant of gravitation", 6.67430e-11, "m³ kg⁻¹ s⁻²", U),
        Constant("h", "Planck constant", 6.62607015e-34, "J s", U, exact = true),
        Constant("ħ", "reduced Planck constant", 1.054571817646156e-34, "J s", U),
        Constant("m_P", "Planck mass", 2.176434e-8, "kg", U),
        Constant("l_P", "Planck length", 1.616255e-35, "m", U),
        Constant("t_P", "Planck time", 5.391247e-44, "s", U),
        Constant("e", "elementary charge", 1.602176634e-19, "C", EM, exact = true),
        Constant("Φ₀", "magnetic flux quantum", 2.067833848461929e-15, "Wb", EM),
        Constant("G₀", "conductance quantum", 7.748091729863649e-5, "S", EM),
        Constant("K_J", "Josephson constant", 4.835978484169836e14, "Hz V⁻¹", EM),
        Constant("R_K", "von Klitzing constant", 25812.80745930451, "Ω", EM),
        Constant("μ_B", "Bohr magneton", 9.2740100657e-24, "J T⁻¹", EM),
        Constant("μ_N", "nuclear magneton", 5.0507837393e-27, "J T⁻¹", EM),
        Constant("α", "fine-structure constant", 7.2973525643e-3, "", AN),
        Constant("R∞", "Rydberg constant", 10973731.568157, "m⁻¹", AN),
        Constant("a₀", "Bohr radius", 5.29177210544e-11, "m", AN),
        Constant("E_h", "Hartree energy", 4.3597447222060e-18, "J", AN),
        Constant("m_e", "electron mass", 9.1093837139e-31, "kg", AN),
        Constant("m_p", "proton mass", 1.67262192595e-27, "kg", AN),
        Constant("m_n", "neutron mass", 1.67492750056e-27, "kg", AN),
        Constant("m_μ", "muon mass", 1.883531627e-28, "kg", AN),
        Constant("m_d", "deuteron mass", 3.3435837768e-27, "kg", AN),
        Constant("m_α", "alpha particle mass", 6.6446573450e-27, "kg", AN),
        Constant("m_p/m_e", "proton–electron mass ratio", 1836.152673426, "", AN),
        Constant("r_e", "classical electron radius", 2.8179403205e-15, "m", AN),
        Constant("λ_C", "Compton wavelength", 2.42631023538e-12, "m", AN),
        Constant("σ_e", "Thomson cross section", 6.6524587051e-29, "m²", AN),
        Constant("μ_e", "electron magnetic moment", -9.2847646917e-24, "J T⁻¹", AN),
        Constant("μ_p", "proton magnetic moment", 1.41060679545e-26, "J T⁻¹", AN),
        Constant("g_e", "electron g-factor", -2.00231930436092, "", AN),
        Constant("N_A", "Avogadro constant", 6.02214076e23, "mol⁻¹", PC, exact = true),
        Constant("k", "Boltzmann constant", 1.380649e-23, "J K⁻¹", PC, exact = true),
        Constant("R", "molar gas constant", 8.31446261815324, "J mol⁻¹ K⁻¹", PC),
        Constant("F", "Faraday constant", 96485.33212331001, "C mol⁻¹", PC),
        Constant("σ", "Stefan–Boltzmann constant", 5.670374419184431e-8, "W m⁻² K⁻⁴", PC),
        Constant("u", "atomic mass constant", 1.66053906892e-27, "kg", PC),
        Constant("M_u", "molar mass constant", 1.00000000105e-3, "kg mol⁻¹", PC),
        Constant("eV", "electronvolt", 1.602176634e-19, "J", PC, exact = true),
        Constant("V_m", "molar volume of ideal gas (0 °C, 101.325 kPa)", 2.2413969545014137e-2, "m³ mol⁻¹", PC),
        Constant("n₀", "Loschmidt constant (0 °C, 101.325 kPa)", 2.686780111798444e25, "m⁻³", PC),
        Constant("b", "Wien wavelength displacement constant", 2.897771955185173e-3, "m K", PC),
        Constant("c₁", "first radiation constant", 3.741771852192757e-16, "W m²", PC),
        Constant("c₂", "second radiation constant", 1.438776877503934e-2, "m K", PC),
        Constant("g_n", "standard acceleration of gravity", 9.80665, "m s⁻²", AD, exact = true),
        Constant("atm", "standard atmosphere", 101325.0, "Pa", AD, exact = true),
    )
}
