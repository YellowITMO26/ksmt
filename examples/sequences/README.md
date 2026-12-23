## KSMT sequences example

A tour of the KSMT sequence theory (`(Seq E)`), run on both solvers that support it: Z3 and cvc5.
The scenarios are adapted from the official cvc5 and Z3 sequence examples.

### Running

Sequences are not published to Maven Central yet, so this project builds KSMT from the sources of this repository
through a composite build (`includeBuild("../..")` in [settings.gradle.kts](settings.gradle.kts)).
From the repository root:

```bash
./gradlew -p examples/sequences run
```

Every scenario runs on Z3 and on cvc5 and checks its own results (expected `SAT`/`UNSAT` answers and model values),
so the run fails if a solver disagrees.

### Scenarios

All code is in [Scenarios.kt](src/main/kotlin/Scenarios.kt); the harness is in
[SequencesExample.kt](src/main/kotlin/SequencesExample.kt).

| # | Scenario                                    | Source                                                                                                    | Features                                                                                                                        |
|---|---------------------------------------------|-----------------------------------------------------------------------------------------------------------|---------------------------------------------------------------------------------------------------------------------------------|
| 1 | Basics                                      | cvc5 [`sequences.cpp`](https://github.com/cvc5/cvc5/blob/main/examples/api/cpp/sequences.cpp)              | `mkSeqSort`, `mkSeqEmpty`, `mkSeqUnit`, n-ary `mkSeqConcat`, `mkSeqLength`, `+`, `.len`, `checkWithAssumptions`, cvc5 logic   |
| 2 | Sequence values and the simplifier          |                                                                                                           | `mkSeqValue`, every operation and its `...NoSimplify` variant, constant folding and its edge cases, SMT-LIB printing            |
| 3 | Point update by splicing                    | [Z3 guide](https://microsoft.github.io/z3guide/docs/theories/Sequences)                                    | `mkSeqExtract`, `mkSeqAt`, `mkSeqUnit`, `+`, `.len`, push/pop                                                                  |
| 4 | Extract vs nth                              | [cvc5 docs](https://cvc5.github.io/docs/latest/theories/sequences.html)                                    | `mkSeqExtract`, `mkSeqNth`, `s[i]`                                                                                              |
| 5 | Prefix + suffix + length make the whole     | [Programming Z3](https://theory.stanford.edu/~nikolaj/programmingz3.html), "Sequences and Strings"        | `mkSeqPrefixOf`, `mkSeqSuffixOf`                                                                                                |
| 6 | Shift equations                             | Programming Z3                                                                                            | Sequence equations: a satisfiable one and an unsatisfiable one that needs induction                                              |
| 7 | Byte stuffing over `(Seq (_ BitVec 8))`     |                                                                                                           | `mkSeqContains`, `mkSeqIndexOf`, `mkSeqReplace`, `mkSeqReplaceAll`, `mkSeqPrefixOf`, `mkSeqSuffixOf`                           |
| 8 | Element sorts                               |                                                                                                           | Bool, Real, BV, FP, arrays, uninterpreted sorts and nested sequences as element sorts                                           |
| 9 | Models and underspecified `nth`             |                                                                                                           | `KSeqValue` in models, `model.eval` of sequence expressions, model completion, out-of-bounds `mkSeqNth` vs `mkSeqAt`            |

### Solver differences shown by the example

- **cvc5** decides sequences inside its strings theory. Its default logic `ALL` includes it; a logic you set yourself
  must include strings, for example `QF_SLIA` (scenario 1).
- **Z3** (5.0.0, as bundled with KSMT) is incomplete for some sequence formulas and answers `UNKNOWN`:
  - an equation with `seq.replace_all` over a symbolic sequence (scenario 7 decodes with cvc5 only, and uses
    `seq.replace_all` on Z3 through model evaluation instead);
  - nested sequences constrained through `seq.len`/`seq.nth` of the outer sequence (scenario 8 uses an explicit
    concatenation instead).
- `seq.nth` out of bounds is underspecified: KSMT keeps such terms unevaluated (scenario 9).

### Not covered

Operations that only one solver provides (`seq.update`, `seq.rev`, `seq.last_indexof`, `seq.map`, `seq.foldl`,
`seq.power`) are not part of KSMT. See the [Sequences section](../../docs/advanced-usage.md#sequences) of the
advanced usage docs for the full API.
