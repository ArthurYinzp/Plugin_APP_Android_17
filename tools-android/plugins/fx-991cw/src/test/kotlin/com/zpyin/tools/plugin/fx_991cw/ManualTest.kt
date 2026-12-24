package com.zpyin.tools.plugin.fx_991cw

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/** The operations of the manual, key by key, against its pictures. */
class ManualTest {
    private fun check(vararg runs: String) {
        assumeTrue(Figures.available)
        val out = StringBuilder()
        for (r in runs) {
            val k = Keys()
            try { k.run(r) } catch (e: Throwable) { out.append("crash in $r: $e at ${e.stackTrace.take(4)}\n") }
            out.append(k.report)
        }
        assertEquals("", out.toString())
    }
    private val line = "<set>[Calc Settings][Input/Output][LineI/LineO]<ac>"
    private val radian = "<set>[Calc Settings][Angle Unit][Radian]<ac>"
    private fun fmt(a: String, b: String) = "<set>[Calc Settings][Number Format][$a][$b]<ac>"

    @Test fun home() = check("{calc_apps01_disp01}")

    @Test fun basics() = check(
        "[Calculate]7*8-4*5={basic_calc01_disp01}",
        "[Calculate]2q3>+!q1>1v2={basic_calc02_disp01}",
        "[Calculate]$line 2q3+1q1q2={basic_calc02_disp02}<ac>1q1q123456={basic_calc02_disp03@}",
        "[Calculate]$line 1q1q1234567={basic_calc02_disp04@}",
        "[Calculate](5²)^3={basic_calc03_disp01}(1+1)^2+2={basic_calc03_disp02}r2>*3={basic_calc03_disp03}<ac>!r5>32={basic_calc03_disp05}10!^={basic_calc03_disp07}1.23e3={basic_calc03_disp08}",
        "[Calculate]$line r2)*3={basic_calc03_disp04}",
        "[Calculate]$line 5!r32)={basic_calc03_disp06}",
        "[Calculate]2+2={basic_calc05_disp01}3+3={basic_calc05_disp02}<up>{basic_calc05_disp03}",
        "[Calculate]4*3+2={basic_calc05_disp04}<left><del><del>-7={basic_calc05_disp05}",
        "[Calculate]3*4=/30={basic_calc06_disp02}123+456=789-a={basic_calc06_disp04}",
        "[Calculate]3+5={basic_calc06_disp11}<var><ok>[Store]<var>{basic_calc06_disp12@}1{basic_calc06_disp14@}={basic_calc06_disp15@}",
        "[Calculate]3+5=<var><ok>[Store]<ac><var><ok>[Recall]{basic_calc06_disp17@}={basic_calc06_disp18}!4*10={basic_calc06_disp19}",
        "[Calculate]<var>36=>123456=>1234567=>12345678=>123456789=>1234567890=>12345000000=>0=>0=<ac><var>{basic_calc06_disp10}",
    )

    @Test fun settings() = check(
        "[Calculate]<set>{calc_apps02_disp02}[Calc Settings]{calc_apps02_disp03}[Input/Output]{calc_apps02_disp04}",
        "[Calculate]${fmt("Fix", "Fix 3")}1/6!={calc_apps02_disp10}",
        "[Calculate]${fmt("Sci", "Sci 3")}1/6!={calc_apps02_disp11}",
        "[Calculate]1/200!={calc_apps02_disp12}",
        "[Calculate]${fmt("Norm", "Norm 2")}1/200!={calc_apps02_disp13}",
        "[Calculate]<cat>{calc_apps03_disp01}<ac><tools>{calc_apps04_disp01}",
        "[Table]<tools>{calc_apps04_disp02}",
        "[Calculate]1q200={calc_apps02_disp05@}<set>[Calc Settings][Input/Output][MathI/DecimalO]<ac>1q200={calc_apps02_disp06@}",
        "[Calculate]<set>[Calc Settings][Input/Output][LineI/LineO]<ac>1q200={calc_apps02_disp08@}",
        "[Calculate]<set>[Calc Settings][Input/Output][LineI/DecimalO]<ac>1q200={calc_apps02_disp09@}",
    )

    @Test fun formats() = check(
        "[Calculate]3/2={changing_calc01_disp02}<fmt>[Decimal]{changing_calc01_disp03}<fmt>[Mixed Fraction]{changing_calc01_disp04}={changing_calc01_disp05}",
        "[Calculate]!7/6={changing_calc02_disp01}<fmt><down>{changing_calc02_disp02}<ok>{changing_calc02_disp03}<fmt>{changing_calc02_disp04}<ok>{changing_calc02_disp05}",
        "[Calculate]1014={changing_calc03_disp01}<fmt>[Prime Factor]{changing_calc03_disp02}",
        "[Calculate]2036162=<fmt>[Prime Factor]{changing_calc03_disp03}",
        "[Calculate]13q4={changing_calc06_disp01%}<fmt>[Mixed Fraction]{changing_calc06_disp02%}<fmt>[Improper Fraction]{changing_calc06_disp03%}",
        "[Calculate]$line 3.25={changing_calc06_disp04%}<fmt>[Improper Fraction]{changing_calc06_disp05%}<fmt>[Mixed Fraction]{changing_calc06_disp06%}",
        "[Calculate]1234={changing_calc08_disp01}<fmt>[ENG Notation]{changing_calc08_disp02}<right>{changing_calc08_disp03}<left>{changing_calc08_disp04}<left>{changing_calc08_disp05}<back>{changing_calc08_disp06}",
        "[Calculate]1.25={changing_calc09_disp01}<fmt>[Sexagesimal]{changing_calc09_disp02}",
        "[Calculate]2!+20!+30!++0!+9!+30!+={changing_calc09_disp03}<fmt>[Decimal]{changing_calc09_disp04}<fmt>[Sexagesimal]{changing_calc09_disp05}",
    )

    @Test fun input() = check(
        "[Calculate]!q{inputting02_disp01@}3>1v2{inputting02_disp02@}>+!q5>3v2={inputting02_disp03@}",
        "[Calculate]1+7q6<left><left>!<del>{inputting02_disp07@}r{inputting02_disp08@}",
        "[Calculate]4*s30)*(30+10*3)={inputting01_disp01}",
        "[Calculate]14/0*2={tech_info01_disp01}<ok>{tech_info01_disp02}<left>1={tech_info01_disp03}",
        "[Calculate]s30)²={faq01_disp01}",
    )

    @Test fun functions() = check(
        "[Calculate]$radian<cat>[Func Analysis][Derivative(d/dχ)]sx)>!7q2={advanced_calc01_disp01}",
        "[Calculate]$line$radian<cat>[Func Analysis][Derivative(d/dχ)]sx)!)!7q2)={advanced_calc01_disp02}",
        "[Calculate]<cat>[Func Analysis][Integration(∫)]!lx)v1u!8={advanced_calc01_disp03}",
        "[Calculate]$line<cat>[Func Analysis][Integration(∫)]!lx)!)1!)!8)={advanced_calc01_disp04}",
        "[Calculate]<cat>[Func Analysis][Summation(Σ)]x+1v1u5={advanced_calc01_disp05}",
        "[Calculate]$line<cat>[Func Analysis][Summation(Σ)]x+1!)1!)5)={advanced_calc01_disp06}",
        "[Calculate]!²1000)={advanced_calc01_disp14}!²2!)16)={advanced_calc01_disp15}l2>16={advanced_calc01_disp16}!l90)={advanced_calc01_disp17}",
        "[Calculate]150*20<cat>[Probability][%]={advanced_calc02_disp01}660/880<cat>[Probability][%]={advanced_calc02_disp02}3500-3500*25<cat>[Probability][%]={advanced_calc02_disp03}",
        "[Calculate](5+3)<cat>[Probability][Factorial(!)]={advanced_calc02_disp04}10<cat>[Probability][Permutation(P)]4={advanced_calc02_disp05}10<cat>[Probability][Combination(C)]4={advanced_calc02_disp06}",
        "[Calculate]1000<cat>[Probability][Random Number]={advanced_calc02_disp07}",
        "[Calculate]<cat>[Numeric Calc][Absolute Value]2-7={advanced_calc03_disp03}",
        "[Calculate]$line<cat>[Numeric Calc][Absolute Value]2-7)={advanced_calc03_disp04}",
        "[Calculate]${fmt("Fix", "Fix 3")}10/3*3={advanced_calc03_disp06}<cat>[Numeric Calc][Round Off]10/3)*3={advanced_calc03_disp07}",
        "[Calculate]!7q2><cat>[Angle/Coord/Sexa][Radians]={advanced_calc04_disp01}",
        "[Calculate]<cat>[Angle/Coord/Sexa][Rect to Polar]r2>!)r2>)={advanced_calc04_disp02}<cat>[Angle/Coord/Sexa][Polar to Rect]r2>!)45)={advanced_calc04_disp03}",
        "[Calculate]<cat>[Hyperbolic/Trig][sinh]1)={advanced_calc05_disp01}s30)={advanced_calc05_disp02}",
        "[Calculate]<set>[Calc Settings][Engineer Symbol][On]<ac>500<cat>[Engineer Symbol][\uE015:Kilo]={advanced_calc06_disp01}999<cat>[Engineer Symbol][\uE015:Kilo]+25<cat>[Engineer Symbol][\uE015:Kilo]={advanced_calc06_disp02}" +
            "<fmt>[ENG Notation]{advanced_calc06_disp03}<right>{advanced_calc06_disp04}<left>{advanced_calc06_disp05}",
        "[Calculate]<cat>[Sci Constants]{advanced_calc07_disp01}[Universal]{advanced_calc07_disp02}<down><ok>{advanced_calc07_disp03@}={advanced_calc07_disp04}",
        "[Calculate]$line 5{advanced_calc08_disp01@}<cat>[Unit Conversions]{advanced_calc08_disp02}[Length]{advanced_calc08_disp03}<right><ok>{advanced_calc08_disp04@}={advanced_calc08_disp05@}",
        "[Calculate]<fn>{regist01_disp01}[Define f(χ)]{regist01_disp02}x²+1{regist01_disp03@}=<fn>[f(χ)]{regist01_disp04@}3)={regist01_disp05}<fn>[Define g(χ)]{regist01_disp06}<fn><ok>x)*2-x{regist01_disp07}",
    )

    @Test fun statistics() {
        val x = "1=2=3=4=5=6=7=8=9=10="
        val one = "[Statistics][1-Variable]<tools>[Frequency][On]<ac>$x{using_calc01_disp13}<down><right><down>2=<down>2=2=2=3=4=2={using_calc01_disp14}<ok>{using_calc01_disp15}"
        val two = "[Statistics][2-Variable]1=1.2=1.5=1.6=1.9=2.1=2.4=2.5=2.7=3={using_calc01_disp19}<down><right>1=1.1=1.2=1.3=1.4=1.5=1.6=1.7=1.8=2={using_calc01_disp20}<ok>{using_calc01_disp21}"
        check(
            "[Statistics][1-Variable]{using_calc01_disp01}<tools>[Frequency][On]<ac>{using_calc01_disp05}",
            "[Statistics][2-Variable]{using_calc01_disp02}<tools>[Frequency][On]<ac>{using_calc01_disp06}",
            "[Statistics][2-Variable]170=179=173=<down><right>66=75=68={using_calc01_disp09}<tools>[Sort][x Ascending]{using_calc01_disp11}<tools>[Sort][y Descending]{using_calc01_disp12}",
            "$one[1-Var Results]{using_calc01_disp16}<down>{using_calc01_disp17}<down>{using_calc01_disp18}",
            "$one[Statistics Calc]{using_calc01_disp34}<cat>[Statistics][Summation][Σx]={using_calc01_disp35}<cat>[Statistics][Mean/Var/Dev...][\uE030]={using_calc01_disp36}",
            "$one[Statistics Calc]2<cat>[Statistics][Norm Dist][▸t]={using_calc01_disp43}<cat>[Statistics][Norm Dist][P(]a)={using_calc01_disp44}",
            "$two[2-Var Results]{using_calc01_disp22}<down>{using_calc01_disp23}<down>{using_calc01_disp24}<down>{using_calc01_disp25}<ac><ok>[Reg Results]{using_calc01_disp26}[y=a+bx]{using_calc01_disp27}<ac><ok>[Reg Results][y=a+bx+cx²]{using_calc01_disp28}",
            "$two[Statistics Calc][y=a+bx]{using_calc01_disp38}<cat>[Statistics][Regression][a]={using_calc01_disp39}<cat>[Statistics][Regression][b]={using_calc01_disp40}<cat>[Statistics][Regression][r]={using_calc01_disp41}",
            "$two[Statistics Calc][y=a+bx]5.5<cat>[Statistics][Regression][ŷ]{using_calc01_disp47}={using_calc01_disp48}",
        )
    }

    @Test fun distribution() = check(
        "[Distribution]{using_calc02_disp01}[Binomial CD]{using_calc02_disp02}[List]2=3=4=5={using_calc02_disp03}<ok>5=0.5={using_calc02_disp05}<ok>{using_calc02_disp06}",
        "[Distribution][Binomial PD][List]1=2=3=<up><up><tools>[Edit][Insert Row]{using_calc02_disp08}",
        "[Distribution][Normal PD]36=35=2={using_calc02_disp09}<ok>{using_calc02_disp10}",
    )

    @Test fun spreadsheet() {
        val a = "[Spreadsheet]7*5=7*6=!42+7="
        check(
            "$a{using_calc03_disp02}<right><up><up><up>!(!41+7={using_calc03_disp03}!(<cat>[Spreadsheet][Grab]<left>{using_calc03_disp04}<ok>+7={using_calc03_disp05}",
            "$a<right><up><up><up>!(!41+7=<left><down><down>!(<cat>[Spreadsheet][Sum]!41<cat>[Spreadsheet][:]!43){using_calc03_disp06}={using_calc03_disp07}",
            "$a<right><up><up><up>!(!41+7=<up><tools>[Fill Formula]2!41-3=<ok><down><del>3={using_calc03_disp08}<ok>{using_calc03_disp09}<right><tools>[Fill Value]!51*3=<ok><down><del>3={using_calc03_disp10}<ok>{using_calc03_disp11}",
        )
    }

    @Test fun table() = check(
        "[Table]{using_calc04_disp01}<tools>[Table Type]{using_calc04_disp06}<ac><tools>[Define f(χ)/g(χ)][Define f(χ)]x²+1q2{using_calc04_disp02@}=<tools>[Define f(χ)/g(χ)][Define g(χ)]x²-1q2{using_calc04_disp03@}=<tools>[Table Range]!-1=1=0.5={using_calc04_disp04}={using_calc04_disp05}",
    )

    @Test fun equation() = check(
        "[Equation]{using_calc05_disp02}[Simul Equation]{using_calc05_disp03}[3 Unknowns]{using_calc05_disp04}1=!-1=1=2=1=1=!-1=0=!-1=1=1=4={using_calc05_disp05}={using_calc05_disp06}<down>{using_calc05_disp07}={using_calc05_disp08}",
        "[Equation][Polynomial]{using_calc05_disp10}[ax²+bx+c]{using_calc05_disp11}1=2=!-2={using_calc05_disp12}={using_calc05_disp13}={using_calc05_disp14}={using_calc05_disp15}={using_calc05_disp16}",
        "[Equation][Polynomial][ax²+bx+c]2=3=4={using_calc05_disp19}={using_calc05_disp20}={using_calc05_disp21}={using_calc05_disp22}={using_calc05_disp23}",
        "[Equation][Polynomial][ax²+bx+c]2=3=4==<fmt>[Polar Coord]{using_calc05_disp25}<fmt>[Rectangular Coord]{using_calc05_disp26}",
        "[Equation][Solver]<var><right>4={using_calc05_disp27}<back>x²-!5q2>!(0{using_calc05_disp28}=[χ]{using_calc05_disp29}1={using_calc05_disp30}=",
    )

    @Test fun inequality() = check(
        "[Inequality]{using_calc06_disp01}[ax²+bx+c]{using_calc06_disp02}[ax²+bx+c≥0]1=2=!-3={using_calc06_disp03}={using_calc06_disp04}",
        "[Inequality]<set>[Calc Settings][Input/Output][MathI/DecimalO]<ac>[ax²+bx+c][ax²+bx+c≥0]1=2=!-3=={using_calc06_disp05}",
    )

    @Test fun complex() = check(
        "[Complex]2+3!9{using_calc07_disp01@}<ac>5<cat>[Complex][∠]30{using_calc07_disp02@}",
        "[Complex](1+!9)^4>+(1-!9)²={using_calc07_disp03}2<cat>[Complex][∠]45={using_calc07_disp04}",
        "[Complex]<set>[Calc Settings][Complex Result][r∠θ]<ac>r2>+r2>!9={using_calc07_disp05}",
        "[Complex]<cat>[Complex][Conjugate]2+3!9)={using_calc07_disp06}<cat>[Numeric Calc][Absolute Value]1+!9={using_calc07_disp07}<cat>[Complex][Argument]1+!9)={using_calc07_disp08}<cat>[Complex][Real Part]2+3!9)={using_calc07_disp09}<cat>[Complex][Imaginary Part]2+3!9)={using_calc07_disp10}",
        "[Complex]r2>+r2>!9={using_calc07_disp11}<fmt>[Polar Coord]{using_calc07_disp12}<fmt>[Rectangular Coord]{using_calc07_disp13}",
    )

    @Test fun baseN() = check(
        "[Base-N]{using_calc08_disp01}<fmt><fmt>11+1={using_calc08_disp02}1010<cat>[Logic Operation][and]1100={using_calc08_disp07}<cat>[Logic Operation][Not]1010)={using_calc08_disp08}",
        "[Base-N]<fmt>1!3+1={using_calc08_disp03}",
        "[Base-N]<cat>[Base Prefix][Decimal(d)]10+<cat>[Base Prefix][Hexadecimal(h)]10+<cat>[Base Prefix][Binary(b)]10+<cat>[Base Prefix][Octal(o)]10={using_calc08_disp04}15*37={using_calc08_disp05}<fmt>{using_calc08_disp06}",
    )

    @Test fun matrix() {
        val a = "[Matrix]<tools>[MatA:None][Confirm]2=1=1=1="
        val abc = a.replace("[Confirm]", "<down><down><ok>").removeSuffix("") + "<ac><tools>[MatB:None]<down><down><ok>2=!-1=!-1=2=<ac>"
        val c = "$abc<tools>[MatC:None]<ok>[2 Rows]<down><ok>[3 Columns]<down><ok>1=0=!-1=0=!-1=1=<ac>"
        fun mat(n: String) = "<cat>[Matrix][Mat$n]"
        fun calc(n: String) = "<cat>[Matrix][Matrix Calc][$n]"
        check(
            "[Matrix]{using_calc09_disp01}<tools>{using_calc09_disp02}[MatA:None]{using_calc09_disp03}<down><down><ok>{using_calc09_disp04}2=1=1=1={using_calc09_disp05}<ok><tools>[MatB:None]<down><down><ok>2=!-1=!-1=2={using_calc09_disp07}<ok>${mat("A")}*${mat("B")}{using_calc09_disp08}={using_calc09_disp09}<back>{using_calc09_disp08}",
            "$abc<tools>[MatA:2×2]{using_calc09_disp11@}[Define New]{using_calc09_disp12}<ok>[2 Rows]<down><ok>[3 Columns]<down><ok>{using_calc09_disp13}1=0=!-1=0=!-1=1={using_calc09_disp14}",
            "[Matrix]<tools>[MatA:None]<down><down><ok>2=1=1=1=<ac><tools>[MatB:None]<down><down><ok>2=3=2=1=<ac>${mat("A")}+${mat("B")}={using_calc09_disp15}",
            "$c${mat("A")}${calc("Matrix Squared")}={using_calc09_disp16}<ac>${mat("A")}${calc("Matrix Cubed")}={using_calc09_disp17}<ac>${mat("A")}${calc("Inverse Matrix")}={using_calc09_disp18}<ac>${calc("Determinant")}${mat("A")})={using_calc09_disp19}",
            "$c${calc("Transposition")}${mat("C")})={using_calc09_disp20}<ac>${calc("Identity")}2)+${mat("A")}={using_calc09_disp21}<ac><cat>[Numeric Calc][Absolute Value]${mat("C")})={using_calc09_disp24}",
        )
    }

    @Test fun vector() {
        fun v(n: String) = "<cat>[Vector][Vct$n]"
        fun calc(n: String) = "<cat>[Vector][Vector Calc][$n]"
        val ab = "[Vector]<tools>[VctA:None]<down><ok>1=2=<ok><tools>[VctB:None]<down><ok>3=4=<ok><tools>[VctC:None]<ok>[3 Dimensions]<down><ok>"
        check(
            "[Vector]{using_calc10_disp01}<tools>{using_calc10_disp02}[VctA:None]{using_calc10_disp03}<down><ok>{using_calc10_disp04}1=2={using_calc10_disp05}<ok><tools>[VctB:None]<down><ok>3=4={using_calc10_disp06}<ok>${v("A")}+${v("B")}{using_calc10_disp07}={using_calc10_disp08}",
            "$ab{using_calc10_disp12}1=2=3={using_calc10_disp13}<ok><tools>[VctC:3]{using_calc10_disp10}[Define New]{using_calc10_disp11}",
            "$ab 2=!-1=2=<ok>${v("A")}${calc("Dot Product")}${v("B")}={using_calc10_disp14}",
            "$ab 2=!-1=2=<ok>${v("A")}${calc("Cross Product")}${v("B")}={using_calc10_disp15}<ac>${calc("Unit Vector")}${v("B")})={using_calc10_disp17}<ac><cat>[Numeric Calc][Absolute Value]${v("C")})={using_calc10_disp18}",
            "$ab 2=!-1=2=<ok>${fmt("Fix", "Fix 3")}${calc("Angle")}${v("A")}!)${v("B")})={using_calc10_disp16}",
        )
    }

    @Test fun ratioAndMathBox() = check(
        "[Ratio][A:B=X:D]3=8=12={using_calc11_disp01}<ok>{using_calc11_disp02}<ok><ac>1=2=10={using_calc11_disp03}={using_calc11_disp04}",
        "[Math Box]{using_calc13_disp03}[Dice Roll]{using_calc13_disp04}<up><ok>{using_calc13_disp13}",
        "[Math Box]{using_calc13_disp11}[Coin Toss]{using_calc13_disp12}",
        "[Math Box][Dice Roll]<ok>[2 Dice]<up><ok>{using_calc13_disp05}",
    )
}
