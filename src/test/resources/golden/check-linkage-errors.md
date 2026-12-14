<!-- bytesearch-report -->
### ByteSearch: :x: 1 error, 1 warning

**Classpath:** Example classpath (2026.12) | 1 ignored by configuration

**By code:** `MISSING_METHOD` 1 | `OVERRIDE_LOST` 1

> No platform classes were given, so references into them can only be reported as warnings.
> Not checked (missing from the classpath): Private (private repository)

#### Consumer 1.0 (1 error, 1 warning)

- **ERROR** `MISSING_METHOD` `t/Api.gone ()V` in target  
  [`c/User.use()V`](https://example.com/src/c/User.java#L4) line 4 - `java.lang.NoSuchMethodError`  
  Method t/Api.gone ()V not found

- **WARNING** `OVERRIDE_LOST` `t/Base.hook (I)V` in target  
  [`c/Sub.hook(I)V`](https://example.com/src/c/Sub.java)  
  c/Sub.hook (I)V no longer overrides t/Base.hook (I)V

<details><summary>Ignored by configuration (1)</summary>

- **ERROR** `MISSING_METHOD` `t/Api.other ()V` in target  
  [`c/User.use()V`](https://example.com/src/c/User.java#L5) line 5 - `java.lang.NoSuchMethodError`  
  Method t/Api.other ()V not found  
  _Ignored: fix pending_

</details>

