# Advanced usage

For basic KSMT usage, please refer to [Getting started](/docs/getting-started.md) guide.

Having tried the essential scenarios, find the [advanced example](/examples/src/main/kotlin/AdvancedExamples.kt) and proceed to advanced usage:

<!-- TOC -->
  * [Working with SMT formulas](#working-with-smt-formulas)
    * [Parsing formulas in SMT-LIB2 format](#parsing-formulas-in-smt-lib2-format)
    * [Default simplification](#default-simplification)
    * [Manual simplification](#manual-simplification)
    * [Expression substitution](#expression-substitution)
    * [Sequences](#sequences)
  * [Working with SMT solvers](#working-with-smt-solvers)
    * [Solver configuration](#solver-configuration)
    * [Solver-independent models](#solver-independent-models)
    * [Solver runner](#solver-runner)
    * [Using custom solvers in a runner](#using-custom-solvers-in-a-runner)
    * [Solver portfolio](#solver-portfolio)
<!-- TOC -->

## Working with SMT formulas

Learn how to parse, simplify, and substitute expressions.

### Parsing formulas in SMT-LIB2 format

KSMT provides an API for parsing formulas in the SMT-LIB2 format.
Currently, KSMT provides a parser implemented on top of the Z3 solver API, and therefore `ksmt-z3` module is 
required for parsing.

```kotlin
val formula = """
    (declare-fun x () Int)
    (declare-fun y () Int)
    (assert (>= x y))
    (assert (>= y x))
"""
with(ctx) {
   val assertions = KZ3SMTLibParser().parse(formula)
}
```

### Default simplification

By default, `KContext` attempts to apply lightweight simplifications when you create an expression. If you do not 
need simplifications, disable them using the `KContext.simplificationMode` parameter.

```kotlin
// Simplification is enabled by default
val simplifyingContext = KContext()

// Disable simplifications on a context level
val nonSimplifyingContext = KContext(simplificationMode = KContext.SimplificationMode.NO_SIMPLIFY)

val simplifiedExpr = with(simplifyingContext) {
   val a by boolSort
   !(a and falseExpr)
}

val nonSimplifiedExpr = with(nonSimplifyingContext) {
   val a by boolSort
   !(a and falseExpr)
}

println(nonSimplifiedExpr) // (not (and a false))
println(simplifiedExpr) // true
```

### Manual simplification

KSMT provides `KExprSimplifier`, so you can manually simplify an arbitrary expression.

```kotlin
// Context does not simplify expressions during creation
val ctx = KContext(simplificationMode = KContext.SimplificationMode.NO_SIMPLIFY)

with(ctx) {
   val a by boolSort
   val nonSimplifiedExpr = !(a and falseExpr)

   val simplifier = KExprSimplifier(ctx)
   val simplifiedExpr = simplifier.apply(nonSimplifiedExpr)

   println(nonSimplifiedExpr) // (not (and a false))
   println(simplifiedExpr) // true
}
```

### Expression substitution

KSMT provides `KExprSubstitutor`, so you can replace all the expression occurrences with another
expression.

```kotlin
val a by boolSort
val b by boolSort
val expr = !(a and b)

val substitutor = KExprSubstitutor(this).apply {
   // Substitute all occurrences of `b` with `false`
   substitute(b, falseExpr)
}

val exprAfterSubstitution = substitutor.apply(expr)

println(expr) // (not (and a b))
println(exprAfterSubstitution) // true
```

### Sequences

A _sequence_ is a finite, ordered collection of terms of one _element sort_, indexed by integers starting at 0.
The sequence sort `(Seq E)` is created with `mkSeqSort(elementSort)` and accepts any element sort: Booleans,
integers, reals, bit-vectors, floating-point numbers, arrays, uninterpreted sorts, and other sequences.
Like every other sort, sequence sorts are interned: two sequence sorts with the same element sort are the same object.

```kotlin
// Sequence sort over any element sort
val intSeq = mkSeqSort(intSort)

// Sequence-valued constants
val xs by intSeq
val ys by intSeq

// Concrete sequence value [1, 2, 3]
val oneTwoThree = mkSeqValue(intSeq, listOf(1.expr, 2.expr, 3.expr))

KZ3Solver(this).use { solver ->
   solver.assert(xs + ys eq oneTwoThree)   // seq.++
   solver.assert(xs.len eq 2.expr)         // seq.len
   solver.assert(ys[0.expr] eq 3.expr)     // seq.nth

   println(solver.check(timeout = 5.seconds)) // SAT

   val model = solver.model()
   val xsValue = model.eval(xs) as KSeqValue<*>
   println(xsValue.elements)  // [1, 2]
   println(model.eval(ys))    // (seq.unit 3)
}
```

#### Operations

Indices and lengths are integers (`KIntSort`). Every operation has a `...NoSimplify` variant that builds exactly the
term you wrote (see [Default simplification](#default-simplification)).

| Factory                                     | SMT-LIB                | Meaning                                                                                 |
|---------------------------------------------|------------------------|-----------------------------------------------------------------------------------------|
| `mkSeqEmpty(sort)`                          | `(as seq.empty S)`     | The empty sequence of `sort`                                                            |
| `mkSeqUnit(element)`                        | `seq.unit`             | A one-element sequence                                                                  |
| `mkSeqConcat(a, b, ...)`, `a + b`           | `seq.++`               | Concatenation of one or more sequences                                                  |
| `mkSeqLength(s)`, `s.len`                   | `seq.len`              | Number of elements                                                                      |
| `mkSeqExtract(s, offset, length)`           | `seq.extract`          | Subsequence of at most `length` elements starting at `offset`; empty if out of bounds   |
| `mkSeqAt(s, index)`                         | `seq.at`               | One-element subsequence at `index`; empty if out of bounds                              |
| `mkSeqNth(s, index)`, `s[index]`            | `seq.nth`              | Element at `index`; underspecified if out of bounds (see below)                         |
| `mkSeqContains(s, sub)`                     | `seq.contains`         | `s` contains `sub`; every sequence contains the empty one                               |
| `mkSeqPrefixOf(prefix, s)`                  | `seq.prefixof`         | `prefix` is a prefix of `s`                                                             |
| `mkSeqSuffixOf(suffix, s)`                  | `seq.suffixof`         | `suffix` is a suffix of `s`                                                             |
| `mkSeqIndexOf(s, sub, start)`               | `seq.indexof`          | Index of the first occurrence of `sub` at or after `start`; `-1` if not found           |
| `mkSeqReplace(s, pattern, replacement)`     | `seq.replace`          | Replace the first occurrence of `pattern`                                               |
| `mkSeqReplaceAll(s, pattern, replacement)`  | `seq.replace_all`      | Replace every occurrence of `pattern`                                                   |
| `mkSeqValue(sort, elements)`                | `seq.unit` / `seq.++`  | A concrete _sequence value_; every element must be a value                              |

The Kotlin DSL provides `+` for concatenation, the `len` property for length, and the indexing operator `s[i]` for
`seq.nth`.

#### Sequence values and models

When every element is an interpreted value, KSMT represents a concrete sequence as a `KSeqValue`.
Array constants and stores are expressions, so a sequence of arrays can evaluate to a unit or concatenation.
Check the result type before accessing `elements`. With model completion, an unconstrained sequence evaluates
to the empty sequence.

In simplify mode (the default), KSMT folds concrete operations during construction. It keeps large expanding
`seq.replace_all` terms compact to bound memory use. The simplifier also applies a few cheap
identities, such as dropping empty operands from a concatenation. The full list is in the
[simplification rules](/ksmt-core/src/main/kotlin/io/ksmt/expr/rewrite/simplify/Rules.md#sequences).

#### Out-of-bounds `nth` is underspecified

`seq.nth` with an index outside `[0, len)` is an _underspecified application_: the theory doesn't fix its result, and
each model may choose any value. KSMT never invents a value for it: the simplifier leaves such a term unevaluated, the
same way it treats division by zero. Use `mkSeqAt`, which is total, if you need a defined result out of bounds.

#### Solver support

| Solver   | Sequences          |
|----------|:------------------:|
| Z3       | :heavy_check_mark: |
| cvc5     | :heavy_check_mark: |
| Bitwuzla |                    |
| Yices2   |                    |

Sequences work through the [solver runner](#solver-runner) and the [solver portfolio](#solver-portfolio).
Bitwuzla and Yices2 throw `KSolverUnsupportedFeatureException` on any sequence sort or term; KSMT doesn't encode
sequences for them.

Known Z3 bugs with nested sequences
([#11544](https://github.com/Z3Prover/z3/issues/11544), [#11545](https://github.com/Z3Prover/z3/issues/11545),
[#11595](https://github.com/Z3Prover/z3/issues/11595)) may cause wrong answers or crashes. KSMT doesn't work around them.

#### Restricting theories

When upgrading, add a `KTheory.Seq` case to exhaustive Kotlin `when` expressions over `KTheory`.

If you call `optimizeForTheories` on a formula with sequences, include `KTheory.Seq` in the theory set. It gives a
logic with strings and integers, such as `QF_SLIA`; Z3 uses its general solver for it. Without `KTheory.Seq`, Z3
throws `KSolverUnsupportedFeatureException` on the first sequence term, and cvc5 throws it on `check`. Bitwuzla and
Yices2 reject `KTheory.Seq` in `optimizeForTheories`.

```kotlin
solver.configure { optimizeForTheories(setOf(KTheory.Seq, KTheory.LIA)) }
```

#### cvc5 logic

cvc5 handles sequences inside its strings theory. The default logic, `ALL`, includes it, so no configuration is
needed. If you set a logic yourself, it must include strings (for example `QF_SLIA`). Otherwise KSMT throws
`KSolverUnsupportedFeatureException` when you assert a sequence formula or pass one as an assumption.

```kotlin
val xs by mkSeqSort(intSort)

KCvc5Solver(this).use { solver ->
   solver.configure { setCvc5Logic("QF_SLIA") } // a logic with strings
   solver.assert(mkSeqContains(xs, mkSeqUnit(42.expr)))
   println(solver.check(timeout = 5.seconds)) // SAT
}
```

Note that cvc5 returns `unknown` for sequences over uninterpreted element sorts under finite model finding.

#### Strings are not supported

KSMT doesn't support the SMT-LIB strings theory yet, and a string isn't a sequence of characters in KSMT. Strings are
planned as a separate sort (see [ADR-0001](/docs/adr/0001-strings-separate-from-sequences.md)). Z3's `String` and
`Unicode` sorts and terms, for example from a parsed SMT-LIB file, are rejected with
`KSolverUnsupportedFeatureException`.

## Working with SMT solvers

Learn how to configure and run solvers, get models, and switch to portfolio mode. 

### Solver configuration

KSMT provides an API for modifying solver-specific parameters.
Since the parameters and their correct values are solver-specific,
KSMT does not perform any checks.
See corresponding solver documentation for a list of available options.

```kotlin
with(ctx) {
   KZ3Solver(this).use { solver ->
      solver.configure {
         // set Z3 solver `random_seed` parameter to 42 
         setZ3Option("random_seed", 42)
      }
   }
}
```

### Solver-independent models

By default, SMT solver models are lazily initialized.
The values of the declared variables are loaded from the underlying solver native model on demand.
Therefore, models become invalid as soon as the solver closes. Moreover, solvers like Bitwuzla invalidate their models 
each time `check-sat` is called.
To overcome these problems, KSMT provides the `KModel.detach` function that allows you to make the model independent of
the underlying native representation.

```kotlin
val a by boolSort
val b by boolSort
val expr = a and b

val (model, detachedModel) = KZ3Solver(this).use { solver ->
   solver.assert(expr)
   println(solver.check()) // SAT
   val model = solver.model()

   // Detach model from solver
   val detachedModel = model.detach()

   model to detachedModel
}

try {
   model.eval(expr)
} catch (ex: Exception) {
   println("Model no longer valid after solver close")
}

println(detachedModel.eval(expr)) // true
```

Note: it is recommended to use `KModel.detach` when you need to keep the model in a `List`, for example.

### Solver runner

SMT solvers may ignore timeouts, or they suddenly crash, thus interrupting the entire application process.
KSMT provides a process-based solver runner: it runs each solver in a separate process.

```kotlin
// Create a long-lived solver manager that manages a pool of solver workers
KSolverRunnerManager().use { solverManager ->

   // Use solver API as usual
   with(ctx) {
      val a by boolSort
      val b by boolSort
      val expr = a and b

      // Create solver using manager instead of direct constructor invocation
      solverManager.createSolver(this, KZ3Solver::class).use { solver ->
         solver.assert(expr)
         println(solver.check()) // SAT
      }
   }
}
```

### Using custom solvers in a runner

Solver runner also supports user-defined solvers. Custom solvers must be registered via `registerSolver` before being used in the runner.

```kotlin
// Create a long-lived solver manager that manages a pool of solver workers
KSolverRunnerManager().use { solverManager ->
   // Register the user-defined solver in a current manager
   solverManager.registerSolver(CustomZ3BasedSolver::class, KZ3SolverUniversalConfiguration::class)

   // Use solver API as usual
   with(ctx) {
      val a by boolSort
      val b by boolSort
      val expr = a and b

      // Create solver using manager instead of direct constructor invocation
      solverManager.createSolver(this, CustomZ3BasedSolver::class).use { solver ->
         solver.assert(expr)
         println(solver.check()) // SAT
      }
   }
}
```

### Solver portfolio

To run solvers in portfolio mode, i.e., to run them in parallel until you get the first result, try the following 
workflow, which is similar to using the solver runner:

```kotlin
// Create a long-lived portfolio solver manager that manages a pool of solver workers
KPortfolioSolverManager(
   // Solvers to include in portfolio
   listOf(KZ3Solver::class, CustomZ3BasedSolver::class)
).use { solverManager ->
   // Since we use the user-defined solver in our portfolio, we must register it in the current manager
   solverManager.registerSolver(CustomZ3BasedSolver::class, KZ3SolverUniversalConfiguration::class)

   // Use solver API as usual
   with(ctx) {
      val a by boolSort
      val b by boolSort
      val expr = a and b

      // Create portfolio solver using manager
      solverManager.createPortfolioSolver(this).use { solver ->
         solver.assert(expr)
         println(solver.check()) // SAT
      }
   }
}
```
