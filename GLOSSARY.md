# KSMT

A unified Kotlin/Java API over several SMT solvers, with a solver-agnostic expression representation.

## Language

### Sequences

**Sequence**:
A finite, ordered collection of terms of one element sort, indexed by integers starting at 0.
_Avoid_: List, array (arrays are a separate theory), string

**Element sort**:
The sort of the terms a sequence contains; part of the sequence sort's identity.
_Avoid_: Item type, inner sort

**Sequence value**:
A concrete sequence whose every element is itself a concrete value; the canonical form a sequence takes in models and after evaluation.
_Avoid_: Sequence literal, seq constant

**Underspecified application**:
An application of a theory operation to arguments outside its defined domain (e.g. taking the element of a sequence at an out-of-bounds index); its result is chosen freely by each model rather than fixed by the theory.
_Avoid_: Undefined behaviour, error case
