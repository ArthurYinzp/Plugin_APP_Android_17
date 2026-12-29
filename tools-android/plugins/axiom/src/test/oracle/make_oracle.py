"""Writes src/test/resources/oracle.tsv: reference values from mpmath (50 digits), independent of the Kotlin engine.

Columns: section, angle unit, expression (or function and arguments), expected value, relative tolerance.
Run: python3 make_oracle.py  (needs mpmath)
"""
import random
from pathlib import Path
from mpmath import mp, mpf, pi, e
import mpmath as m

mp.dps = 50
random.seed(20261224)
rows = []
UNIT = {"DEG": pi / 180, "RAD": mpf(1), "GRA": pi / 200}


def add(sec, ang, expr, val, tol=1e-13):
    val = mpf(val)
    assert m.isfinite(val), expr
    rows.append((sec, ang, expr, m.nstr(val, 20, min_fixed=0, max_fixed=0), "%g" % tol))


def dec(lo, hi, n=4):
    return f"{random.uniform(lo, hi):.{n}f}"


# ---- one-argument functions
for ang, u in UNIT.items():
    full = 2 * pi / u
    pts = [dec(-3 * float(full), 3 * float(full), 3) for _ in range(8)] + ["0.000001", "123456789.5", "-98765432.1"]
    if ang == "DEG":
        pts += ["180.0000001", "89.9999999", "359.99999999", "0.5", "1000000000000.25"]
    if ang == "GRA":
        pts += ["200.0000001", "99.9999999"]
    for p in pts:
        x = mpf(p) * u
        for name, f in [("sin", m.sin), ("cos", m.cos), ("tan", m.tan), ("sec", m.sec), ("csc", m.csc), ("cot", m.cot)]:
            add("calc", ang, f"{name}({p})", f(x), 2e-13)
    for p in ["0.1234", "-0.77", "0.999999", "0.00001", "-0.95"]:
        for name, f in [("asin", m.asin), ("acos", m.acos), ("atan", m.atan)]:
            add("calc", ang, f"{name}({p})", f(mpf(p)) / u)
for p in ["1÷7", "9÷7", "100001÷7", "-123÷11"]:
    a, b = p.split("÷")
    for name, f in [("sin", m.sin), ("cos", m.cos), ("tan", m.tan)]:
        add("calc", "RAD", f"{name}(({p})π)", f(mpf(a) / mpf(b) * pi))

for p in ["0.0001", "0.37", "1.0000001", "2.5", "17.3", "123.456"]:
    x = mpf(p)
    for name, f in [("ln", m.log), ("log", m.log10), ("log2", lambda t: m.log(t, 2)), ("sinh", m.sinh), ("cosh", m.cosh), ("tanh", m.tanh),
                    ("asinh", m.asinh), ("√", m.sqrt), ("∛", m.cbrt), ("exp", m.exp), ("tenpow", lambda t: mpf(10) ** t)]:
        if name == "cosh" and x > 200:
            continue
        add("calc", "RAD", f"{name}({p})", f(x), 1e-13 if p != "1.0000001" else 3e-10 if name in ("ln", "log", "log2") else 1e-13)
    add("calc", "RAD", f"logb(3,{p})", m.log(x, 3), 3e-10 if p == "1.0000001" else 1e-13)
    add("calc", "RAD", f"root(5,{p})", m.root(x, 5))
    add("calc", "RAD", f"{p}^(2.7)", x ** mpf("2.7"))
    add("calc", "RAD", f"{p}^(-3)", x ** -3)
for p in ["1.0001", "2.5", "99"]:
    add("calc", "RAD", f"acosh({p})", m.acosh(mpf(p)), 1e-11)
for p in ["-0.99", "0.0001", "0.6"]:
    add("calc", "RAD", f"atanh({p})", m.atanh(mpf(p)), 1e-11)

# ---- exact arithmetic that ends in a decimal
s2, s3, s5 = m.sqrt(2), m.sqrt(3), m.sqrt(5)
for expr, v in [
    ("(1-√2)^(30)", (1 - s2) ** 30), ("(√3-2)^(41)", (s3 - 2) ** 41), ("(2-√5)^(60)", (2 - s5) ** 60),
    ("(√2-1)^(50)", (s2 - 1) ** 50), ("1÷(√5-2)^(20)", 1 / (s5 - 2) ** 20), ("√(10^12+1)-10^6", m.sqrt(mpf(10) ** 12 + 1) - 10 ** 6),
    ("355÷113-π", mpf(355) / 113 - pi), ("30C15÷30P5", m.binomial(30, 15) / m.ff(30, 5)),
    ("170!", m.factorial(170)), ("1000C500", m.binomial(1000, 500)), ("69!÷67!", 69 * 68),
    ("2÷3+5÷7×1.25", mpf(2) / 3 + mpf(5) / 7 * mpf("1.25")), ("1÷2π", 1 / (2 * pi)), ("-2^(4)", -16), ("2^(3)!", 40320),
    ("2^(3)^(2)", 64), ("5%", mpf("0.05")), ("2^(5)%", mpf("0.32")), ("3^(2)⁻¹", mpf(1) / 9), ("7mod", None),
    ("mod(-7,3)", 2), ("mod(7.5,2)", 1.5), ("gcd(84,-36)", 12), ("lcm(84,36)", 252), ("round(2.345,2)", mpf("2.35")), ("round(1234,-2)", 1200),
    ("floor(-2.5)", -3), ("ceil(-2.5)", -2), ("floor(ln(e^(3)))", 3), ("dms(12,30,18)", mpf("12.505")), ("dms(-0.5,30,0)", -1), ("e^(π)-π", e ** pi - pi),
    ("10∠0÷2∠60", 5), ("abs(10∠0÷2∠60)", 5), ("Re(5∠30×2)", 10 * m.cos(m.radians(30))),
]:
    if v is None:
        continue
    if expr.startswith("10∠0÷2∠60"):
        continue
    add("calc", "DEG", expr.replace("C", "nCr").replace("P", "nPr"), v)

# ---- derivatives
D = [
    ("sin(x)", m.sin, ["0.3", "2", "-4.7"]), ("tan(x)", m.tan, ["1.2"]), ("asin(x)", m.asin, ["0.95", "-0.999", "0.1"]),
    ("acos(x)", m.acos, ["0.95"]), ("atan(x)", m.atan, ["10", "0"]), ("sinh(x)", m.sinh, ["1.5"]), ("cosh(x)", m.cosh, ["1.5"]),
    ("tanh(x)", m.tanh, ["0.4"]), ("asinh(x)", m.asinh, ["2"]), ("acosh(x)", m.acosh, ["1.01"]), ("atanh(x)", m.atanh, ["0.98"]),
    ("ln(x)", m.log, ["0.001", "5"]), ("log2(x)", lambda x: m.log(x, 2), ["0.05", "9"]), ("logb(x,7)", lambda x: m.log(7) / m.log(x), ["3"]),
    ("log(x)", m.log10, ["0.01"]), ("√(x)", m.sqrt, ["0.01", "4"]), ("root(3,x)", m.cbrt, ["8", "0.001"]), ("x^(x)", lambda x: x ** x, ["0.05", "2.5"]),
    ("2^(x)", lambda x: mpf(2) ** x, ["3"]), ("e^(-x^(2))", lambda x: m.exp(-x * x), ["1.3"]), ("1÷(1+x²)", lambda x: 1 / (1 + x * x), ["0.7"]),
    ("frac(sin(x),x)", lambda x: m.sin(x) / x, ["0.0001", "3"]), ("abs(x-3)", lambda x: abs(x - 3), ["1", "5"]),
    ("x³-2x+1", lambda x: x ** 3 - 2 * x + 1, ["0", "1000", "-2"]), ("sec(x)", m.sec, ["0.8"]), ("csc(x)", m.csc, ["0.8"]), ("cot(x)", m.cot, ["0.8"]),
    ("sin(x)^(cos(x))", lambda x: m.sin(x) ** m.cos(x), ["1"]), ("x⁻¹", lambda x: 1 / x, ["0.02"]), ("x%", lambda x: x / 100, ["7"]),
    ("integ(x^(2),0,x)", lambda x: x ** 3 / 3, ["2"]), ("ln(sin(x))", lambda x: m.log(m.sin(x)), ["0.02"]),
]
for body, f, pts in D:
    for p in pts:
        add("deriv", "RAD", f"deriv({body},{p})", m.diff(f, mpf(p), h=mpf(10) ** -18), 1e-7 if "integ" in body else 1e-6 if body == "frac(sin(x),x)" else 1e-11)
for p in ["30", "200"]:
    add("deriv", "DEG", f"deriv(sin(x),{p})", m.cos(m.radians(mpf(p))) * pi / 180, 1e-12)
add("deriv", "DEG", "deriv(atan(x),2)", 1 / mpf(5) * 180 / pi, 1e-12)

# ---- integrals
for expr, v, tol in [
    ("integ(1÷√(x),0,1)", 2, 1e-9), ("integ(ln(x),0,1)", -1, 1e-10), ("integ(frac(sin(x),x),-1,1)", 2 * m.si(1), 1e-11),
    ("integ(frac(sin(x),x),0,50)", m.si(50), 1e-10), ("integ(√(1-x^(2)),-1,1)", pi / 2, 1e-10), ("integ(floor(x),0,5.5)", mpf("12.5"), 1e-10),
    ("integ(abs(x-0.3),0,1)", (mpf("0.09") + mpf("0.49")) / 2, 1e-11), ("integ(e^(-(x-300)^(2)),0,1000)", m.sqrt(pi), 1e-10),
    ("integ(sin(x)^(2),0,100)", 50 - m.sin(200) / 4, 1e-11), ("integ(sin(100x),0,3)", (1 - m.cos(300)) / 100, 1e-10),
    ("integ(x^(-0.9),0,1)", 10, 1e-4), ("integ(1÷(1+x^(2)),-1000,1000)", 2 * m.atan(1000), 1e-11), ("integ(e^(x),2,0)", 1 - e ** 2, 1e-12),
    ("integ(x^(10),-1,2)", (mpf(2) ** 11 + 1) / 11, 1e-12), ("integ(1ᴇ-20x²,0,1)", mpf(10) ** -20 / 3, 1e-11),
    ("integ(integ(x^(2),0,x),0,1)", mpf(1) / 12, 1e-10), ("integ(tan(x),0,1.5707)", -m.log(m.cos(mpf("1.5707"))), 1e-9),
]:
    add("integ", "RAD", expr, v, tol)
add("integ", "DEG", "integ(sin(x),0,180)", 360 / pi, 1e-11)

# ---- sums
add("sum", "RAD", "sum(1÷x^(2),1,2000)", m.nsum(lambda k: 1 / k ** 2, [1, 2000]))
add("sum", "RAD", "sum((-1)^(x)÷x,1,999)", m.fsum(mpf(-1) ** k / k for k in range(1, 1000)))
add("sum", "RAD", "prod(1+1÷x,1,500)", 501)
add("sum", "RAD", "sum(1÷x!,0,20)", m.fsum(1 / m.factorial(k) for k in range(21)))
add("sum", "RAD", "sum(e^(-x),0,40)", m.fsum(m.exp(-k) for k in range(41)))


# ---- distributions
def dist(name, args, v, tol=1e-11):
    add("dist", name, " ".join(args), v, tol)


def bin_pmf(k, n, p):
    return m.exp(m.loggamma(n + 1) - m.loggamma(k + 1) - m.loggamma(n - k + 1) + k * m.log(p) + (n - k) * m.log(1 - p))


for x, s, mu in [("0", "1", "0"), ("1.96", "1", "0"), ("-8", "1", "0"), ("130", "15", "100"), ("-37", "1", "0")]:
    z = (mpf(x) - mpf(mu)) / mpf(s)
    dist("normalPd", [x, s, mu], m.npdf(z) / mpf(s))
    dist("normalCdf", [x, s, mu], m.erfc(-z / s2) / 2, 1e-12)
for p in ["1e-300", "1e-12", "0.001", "0.3", "0.5", "0.975", "0.999999"]:
    dist("normalInv", [p, "1", "0"], 0 if p == "0.5" else (-m.erfinv(1 - 2 * mpf(p)) * s2 if mpf(p) > mpf(10) ** -40 else m.findroot(lambda z: m.log(m.erfc(-z / s2) / 2) - m.log(mpf(p)), -37)), 1e-11)
for k, n, p in [(4, 10, "0.5"), (0, 1000, "0.001"), (50, 100, "0.37"), (500000, 1000000, "0.5"), (300010000, 1000000000, "0.3"), (3, 100000000, "0.00000003"), (99999, 100000, "0.9999")]:
    dist("binomialPd", [str(k), str(n), p], bin_pmf(k, n, mpf(p)), 1e-11)
mp.dps = 60
for k, n, p in [(4, 10, "0.5"), (30, 100, "0.37"), (505, 1000, "0.5"), (20, 1000, "0.001"), (500500, 1000000, "0.5")]:
    P = mpf(p)
    lo = k + 1 > n * P
    # sum the tail directly from the largest term
    t = bin_pmf(k, n, P); acc = mpf(0); j = k
    while j >= 0 and (t > acc * mpf(10) ** -30):
        acc += t; t = t * j / (n - j + 1) * (1 - P) / P if j > 0 else 0; j -= 1
        if j < 0: break
    dist("binomialCdf", [str(k), str(n), p], acc, 1e-10)
mp.dps = 50
for k, l in [(0, "3"), (4, "3"), (1000, "1000"), (1000300, "1000000"), (120, "100")]:
    L = mpf(l)
    dist("poissonPd", [str(k), l], m.exp(k * m.log(L) - L - m.loggamma(k + 1)), 1e-11)
    if k <= 1000:
        dist("poissonCdf", [str(k), l], m.gammainc(k + 1, L, regularized=True), 1e-10)


def t_cdf(t, v):
    ib = m.betainc(v / 2, mpf(1) / 2, 0, v / (v + t * t), regularized=True)
    return ib / 2 if t < 0 else 1 - ib / 2


for t, v in [("0.5", "10"), ("-2.228", "10"), ("-40", "5"), ("0.0001", "3"), ("-1.96", "100000"), ("2.5", "1"), ("-1.2", "2.5")]:
    T, V = mpf(t), mpf(v)
    dist("studentTPd", [t, v], m.gamma((V + 1) / 2) / m.gamma(V / 2) / m.sqrt(V * pi) * (1 + T * T / V) ** (-(V + 1) / 2) if V < 1000 else m.exp(m.loggamma((V + 1) / 2) - m.loggamma(V / 2) - m.log(V * pi) / 2 - (V + 1) / 2 * m.log(1 + T * T / V)), 1e-11)
    dist("studentTCdf", [t, v], t_cdf(T, V), 1e-10)
for x, v in [("0.5", "10"), ("18.307", "10"), ("0.001", "1"), ("1100", "1000"), ("0.2", "0.5")]:
    X, V = mpf(x), mpf(v)
    dist("chiSquarePd", [x, v], m.exp((V / 2 - 1) * m.log(X) - X / 2 - V / 2 * m.log(2) - m.loggamma(V / 2)), 1e-11)
    dist("chiSquareCdf", [x, v], m.gammainc(V / 2, 0, X / 2, regularized=True), 1e-10)
for x, a, b in [("0.5", "5", "10"), ("3.33", "5", "10"), ("1.1", "200", "300"), ("0.01", "1", "1"), ("250", "2", "3")]:
    X, A, B = mpf(x), mpf(a), mpf(b)
    dist("fCdf", [x, a, b], m.betainc(A / 2, B / 2, 0, A * X / (A * X + B), regularized=True), 1e-10)
    dist("fPd", [x, a, b], m.exp((A * m.log(A * X) + B * m.log(B) - (A + B) * m.log(A * X + B)) / 2 - m.log(X) - (m.loggamma(A / 2) + m.loggamma(B / 2) - m.loggamma((A + B) / 2))), 1e-11)


# ---- random expressions: checks precedence, implicit multiplication and exact arithmetic together
class Bad(Exception):
    pass


def tree(d):
    """(text, value, binding power) with parentheses only where the documented precedence needs them."""
    if d == 0 or random.random() < 0.12:
        k = random.random()
        if k < 0.55:
            n = random.randint(1, 12); return str(n), mpf(n), 100
        if k < 0.8:
            s = dec(0.1, 9, 2); return s, mpf(s), 100
        return random.choice([("π", +pi, 100), ("e", +e, 100), ("√(2)", m.sqrt(2), 100), ("√(12)", m.sqrt(12), 100)])

    def par(t, need):
        return t[0] if t[2] >= need else f"({t[0]})"
    op = random.choice("++--××÷÷^²!iFfn%")
    a = tree(d - 1)
    if op in "+-×÷":
        b = tree(d - 1)
        bp = 10 if op in "+-" else 20
        if op == "÷" and abs(b[1]) < mpf(10) ** -6:
            raise Bad
        v = {"+": lambda: a[1] + b[1], "-": lambda: a[1] - b[1], "×": lambda: a[1] * b[1], "÷": lambda: a[1] / b[1]}[op]()
        r = b[0] if b[2] > bp and not b[0].startswith("-") else f"({b[0]})"
        return par(a, bp) + op + r, v, bp
    if op == "^":
        n = random.choice(["2", "3", "-1", "-2", "1÷2", "0.5"])
        q = mpf(1) / 2 if n in ("1÷2", "0.5") else mpf(n)
        if q == 0.5 and a[1] < 0 or a[1] == 0:
            raise Bad
        return par(a, 60) + f"^({n})", a[1] ** q, 50
    if op == "²":
        return par(a, 60) + "²", a[1] ** 2, 50
    if op == "%":
        return par(a, 60) + "%", a[1] / 100, 50
    if op == "!":
        n = random.randint(0, 9); return f"{n}!", m.factorial(n), 50
    if op == "n":
        return "-" + par(a, 35), -a[1], 35
    if op == "F":
        b = tree(d - 1)
        if abs(b[1]) < mpf(10) ** -6:
            raise Bad
        return f"frac({a[0]},{b[0]})", a[1] / b[1], 100
    if op == "i":  # implicit product, binds tighter than × and ÷
        n = random.randint(2, 9)
        return f"{n}({a[0]})", n * a[1], 30
    name, f = random.choice([("sin", m.sin), ("cos", m.cos), ("atan", m.atan), ("ln", m.log), ("√", m.sqrt), ("abs", abs), ("exp", m.exp), ("tanh", m.tanh), ("∛", lambda x: m.sign(x) * m.cbrt(abs(x)))])
    if name in ("ln", "√") and a[1] <= 0 or name == "exp" and abs(a[1]) > 50 or name in ("sin", "cos") and abs(a[1]) > 1000:
        raise Bad
    return f"{name}({a[0]})", f(a[1]), 100


count = 0
while count < 700:
    try:
        t, v, _ = tree(random.randint(2, 4))
    except (Bad, ZeroDivisionError, OverflowError):
        continue
    if isinstance(v, m.mpc) or not (mpf(10) ** -4 < abs(v) < mpf(10) ** 12):
        continue
    add("fuzz", "RAD", t, v, 1e-10)
    count += 1

# ---- polynomial equations: every distinct root, real ones as text
for _ in range(120):
    deg = random.randint(2, 4)
    roots, text = [], str(random.choice([1, 2, -3, 5]))
    while len(roots) < deg:
        a, b = random.randint(-40, 40), random.randint(1, 9)
        roots.append(mpf(a) / b)
        text += f"({b}x{'-' if a >= 0 else '+'}{abs(a)})"
    rows.append(("solve", "RAD", text + "=0", " ".join(m.nstr(r, 20) for r in sorted(set(roots))), "1e-12"))
for _ in range(80):
    c = [random.randint(-20, 20) for _ in range(random.randint(3, 5))]
    if c[-1] == 0 or c[0] == 0:
        continue
    rs = m.polyroots(list(reversed(c)), maxsteps=500, extraprec=400)
    re = sorted(m.re(r) for r in rs if abs(m.im(r)) < mpf(10) ** -25)
    if any(re[i + 1] - re[i] < mpf(10) ** -10 for i in range(len(re) - 1)) or any(0 < abs(m.im(r)) < mpf(10) ** -3 for r in rs if abs(m.im(r)) > mpf(10) ** -25):
        continue
    text = "+".join(f"({k})x^({i})" if i else f"({k})" for i, k in enumerate(c))
    rows.append(("solve", "RAD", text + "=0", " ".join(m.nstr(r, 20) for r in re), "1e-11"))

# ---- regression and one-variable statistics (exact normal equations)
for model in ["LINEAR", "QUADRATIC", "LOG", "E_EXP", "AB_EXP", "POWER", "INVERSE"]:
    for base in [0, 2000]:
        xs = [mpf(base + i) + mpf(random.randint(0, 9)) / 10 for i in range(1, 9)]
        ys = [mpf(random.randint(10, 900)) / 10 for _ in xs]
        X = [m.log(x) if model in ("LOG", "POWER") else 1 / x if model == "INVERSE" else x for x in xs]
        Y = [m.log(y) if model in ("E_EXP", "AB_EXP", "POWER") else y for y in ys]
        k = 3 if model == "QUADRATIC" else 2
        A = m.matrix(k, k); B = m.matrix(k, 1)
        for i in range(k):
            B[i] = m.fsum(y * x ** i for x, y in zip(X, Y))
            for j in range(k):
                A[i, j] = m.fsum(x ** (i + j) for x in X)
        co = [m.lu_solve(A, B)[i] for i in range(k)] + [mpf(0)] * (3 - k)
        if model in ("E_EXP", "AB_EXP", "POWER"):
            co[0] = m.exp(co[0])
        if model == "AB_EXP":
            co[1] = m.exp(co[1])
        n = len(xs); mean = m.fsum(xs) / n
        sd = m.sqrt(m.fsum((x - mean) ** 2 for x in xs) / (n - 1))
        rows.append(("stats", model, " ".join(m.nstr(x, 8) for x in xs) + "|" + " ".join(m.nstr(y, 8) for y in ys),
                     " ".join(m.nstr(c, 20, min_fixed=0, max_fixed=0) for c in co + [sd]), "1e-7" if base else "1e-10"))

out = Path(__file__).resolve().parent.parent / "resources" / "oracle.tsv"
out.write_text("\n".join("\t".join(r) for r in rows) + "\n", encoding="utf-8")
print(len(rows), "rows")
