# Strings will be a separate sort, not a sequence of characters

KSMT adds the sequence theory first and defers strings. When strings arrive they will be their own sort with SMT-LIB Unicode Strings semantics, not an alias of a sequence over a character sort. We follow SMT-LIB and cvc5 (where strings and sequences are distinct) rather than Z3 (where `String` is literally `(Seq Unicode)`), so the core expression model stays solver-agnostic and matches the standard.

## Consequences

- Until strings are supported, the Z3 converter must reject Z3's `String` / `Unicode` sorts with an unsupported-feature error instead of turning them into sequences, even though Z3 reports them as sequence sorts.
- When strings are added, the Z3 bridge has to map between KSMT strings and Z3 `(Seq Unicode)` explicitly; sequence operations applied to strings in Z3 terms must be converted to string operations, not sequence ones.
