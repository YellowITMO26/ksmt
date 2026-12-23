# ksmt-adt

Refined algebraic-datatype (ADT) support for solvers without native ADT handling.

## Supported backends

| Backend | ADT support |
|---|---|
| Z3 | Native |
| cvc5 | Native |
| Yices2 | Refined |
| Bitwuzla | Refined |

## Capability matrix

| Feature | Z3 | cvc5 | Yices2 | Bitwuzla |
|---|---:|---:|---:|---:|
| constructor / tester / selector / update-field | yes | yes | yes | yes |
| equality / distinct | yes | yes | yes | yes |
| recursive ADT | yes | yes | bounded | bounded |
| mutual recursion | yes | yes | bounded | bounded |
| parametric instance | yes | yes | yes | yes |
| `Bool` / `BitVec` / uninterpreted-sort fields | yes | yes | yes | yes |
| `Int` / `Real` fields | yes | yes | yes | no |
| floating-point fields | yes | yes | yes [^1] | yes |
| array field | yes | yes [^2] | yes | no |
| quantified ADT | yes | yes | no | no |

[^1]: Yices2 has no floating-point theory, so `ksmt-symfpu` is required, see [below](#floating-point-fields-with-yices2).
    The built-in `KYicesSolver` runner configuration doesn't include it and rejects such fields.

[^2]: cvc5 returns `UNKNOWN` for datatypes that are recursive through an array field.

`no` means the feature is rejected before `check` with a single
`KSolverUnsupportedFeatureException`; it is never reported as `UNKNOWN`.

## Usage

ADT-capable solvers are created through the standard runner API:

```kotlin
KSolverRunnerManager(workerPoolSize = 2).use { manager ->
    manager.createSolver(ctx, KBitwuzlaSolver::class).use { solver ->
        solver.assert(ctx.mkEq(xs, cons(head, tail)))
        solver.check(10.seconds)
    }
}
```

Direct `KYicesSolver(ctx)` and `KBitwuzlaSolver(ctx)` construction remains native-only and does not enable ADT refinement.
Wrap the solver with `KAdtRefinementAdapter` to use it without the runner.

### Floating-point fields with Yices2

Combine `ksmt-adt` with `ksmt-symfpu`. The ADT adapter must be the outer one,
because `KSymFpuSolver` doesn't rewrite floating-point sorts inside datatypes:

```kotlin
class YicesWithFpAndAdt(ctx: KContext) :
    KSolver<KYicesSolverConfiguration> by KAdtRefinementAdapter(KSymFpuSolver(KYicesSolver(ctx), ctx), ctx)
```

To use it with the runner, register it as a custom solver.
The support kind is `Native` because the solver handles ADTs by itself:

```kotlin
val capability = KAdtCapability(
    solver = YicesWithFpAndAdt::class,
    supportKind = KAdtSupportKind.Native,
    supportedFeatures = KYicesAdtCapability.supportedFeatures + KAdtFeature.FieldFp
)
manager.registerSolver(YicesWithFpAndAdt::class, KYicesSolverUniversalConfiguration::class, capability)
```

Rounding mode fields are not supported by `ksmt-symfpu`.
