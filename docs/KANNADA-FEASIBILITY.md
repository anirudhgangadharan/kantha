# Kannada and Kannada–English dictation

Kanglish mode should preserve the spoken words. It should render Kannada in Latin script, retain English words and avoid translating either language. For example, “ನಾಳೆ meeting ಇದೆ” can render as “Naale meeting ide.” Kannada mode would retain Kannada script. Allow regional pronunciations and common Roman spelling variants in evaluation.

## Evidence

| Candidate | Verified or documented evidence | Fit |
| --- | --- | --- |
| Telegram TinyASR | The pinned API v10 loaded both official packs on the host. The shipping pack reports `en ru uk`. The 37.0 MiB Kannada pack reports `ta te kn ml`. The C API accepts one language per session. Upstream reports 19.0% WER and 6.1% CER for Kannada on FLEURS. | First candidate for Kannada-script dictation. Separate packs and a single decoder language leave within-sentence switching unverified. |
| AI4Bharat IndicConformer Kannada | Repository metadata lists Kannada and MIT. The NeMo checkpoint requires repository access. | A Kannada-script comparison candidate if access and mobile runtime requirements can be met. |
| Whisper base multilingual | OpenAI's tokenizer includes Kannada and English. OpenAI releases the original code and weights under MIT. The whisper.cpp base Q5_1 artifact is approximately 57 MiB. | A mixed-language comparison candidate. Verify preservation of English words and Kannada wording on the same utterance, then measure mobile costs. |

The Kannada TinyASR archive matched upstream SHA-256 `650a602c38c3472f0edc7aed79419fa059dc1b8887dc2e49e2333503add04853` at the revision used by Kantha. The host probe enumerated the language identifiers using `tinyasr_lang_count` and `tinyasr_lang`. The published Kannada benchmark uses monolingual speech. Kantha's own mixed-language accuracy, transliteration accuracy, thermal behavior, and battery use remain unmeasured.

Sources: [TinyASR card and benchmark](https://huggingface.co/TelegramMessenger/TinyASR/blob/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/README.md), [pinned Kannada archive](https://huggingface.co/TelegramMessenger/TinyASR/tree/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models), [runtime API](../native/tinyasr/include/tinyasr.h), [IndicConformer Kannada](https://huggingface.co/ai4bharat/indicconformer_stt_kn_hybrid_rnnt_large), [OpenAI Whisper](https://github.com/openai/whisper), [whisper.cpp quantized builds](https://huggingface.co/ggerganov/whisper.cpp/tree/main).

## Validation before integration

1. Record at least 50 consented utterances from at least three speakers. Use 15 Kannada, 15 English and 20 genuinely mixed clips. Include slang, names, numerals and switches in both directions. Keep recordings and references local.
2. Establish human-reviewed references in both scripts with accepted Roman variants. Report normalized WER for English and mixed output, Kannada CER, and the counts of omitted, translated and misrendered words. Score script conversion separately on reference text to distinguish transliteration errors from speech recognition errors.
3. Benchmark candidates on the OnePlus in airplane mode. Log model size, cold load, real-time factor, peak PSS, p95 stop-to-final, thermal state and battery drain. Compare with the current English build using the same input and device conditions. Review the results and representative errors before approving an engine or language release.
4. If approved, expose the verified modes under Settings and keep extra model packs optional. Recheck microphone and saved audio, cancellation, clipboard fallback, cursor insertion, model recovery and English regressions before release.

## Run the host comparison

On Linux, install FFmpeg and install `faster-whisper==1.2.1` in a local Python environment and download [the pinned CTranslate2 Whisper base snapshot](https://huggingface.co/Systran/faster-whisper-base/tree/ebe41f70d5b6dfa9166e2c581c45c9c0cfc57b66) to a local directory. The host scorer loads that directory directly and uses CPU INT8 inference, beam four and one thread by default. The short-clip pilot uses deterministic decoding with a 96-token limit and omits timestamps.

Create a local JSON array with the fields `audio`, `reference` and `group` for each clip. Use paths relative to the manifest directory. Keep English words in Latin script and Kannada words in Kannada script in the reference. Use `en`, `kn` and `mixed` as group labels. Store the manifest and recordings outside the repository.

```sh
python scripts/evaluate_kanglish.py /local/whisper-base /local/clips.json
```

The scorer runs automatic language detection and fixed Kannada transcription. It emits aggregate word error rate, Kannada character error rate, Latin-word error rate and decode real-time factor by group. Model load time and peak host RSS cover the process, including Python and dependencies. Scoring is case-insensitive and ignores punctuation. A reference with no tokens for a metric yields a null rate. This measures recognition in Kannada script before any transliteration.

## Roman spelling check

A host ICU 76 check applied `Kannada-Latin; Latin-ASCII` only to Kannada spans in four example sentences. It preserved the English spans in all four. One result matched the requested colloquial spelling exactly, ignoring case. Script conversion is feasible, but a stock transliterator alone gives different spellings from conversational Roman Kannada. Evaluate acceptable spelling variants separately from speech recognition.

## Host pilot

The pilot used three English, three Kannada and six mixed eSpeak NG 1.52 clips. Each mixed clip joins the corresponding voices with a short gap. A second control used the first six distinct reference sentences read from the pinned Kannada FLEURS test archive. The FLEURS clips contain human read speech and are Kannada-only. These small samples test recognition and reveal failures. They do not estimate conversational accuracy on the target phone. [FLEURS test source, CC BY 4.0](https://huggingface.co/datasets/google/fleurs/tree/70bb2e84b976b7e960aa89f1c648e09c59f894dd/data/kn_in).

TinyASR used the same API v10 file runner and beam width as Kantha, with the decoder language set to Kannada in a temporary host-only build. It reached 8.4% WER and 1.5% Kannada CER on the six human clips. Kannada CER was 100% on the synthetic Kannada and mixed groups. On the six synthetic mixed clips, WER was 84.6% with the English pack and 96.2% with the Kannada pack.

Whisper base ran locally with faster-whisper 1.2.1 and CTranslate2 4.9.5. The verified model file was 138.5 MiB. With two host threads, mixed-clip decode RTF was 0.673 in automatic mode and 0.470 in fixed Kannada mode. Model construction took 0.318 s and peak process RSS was approximately 324 MiB. TinyASR timings include loading per clip and measure a different workload. Neither host measurement establishes handset latency, memory use, or battery cost.

| Candidate | Synthetic mixed WER | Synthetic mixed Latin-word error | Kannada read-speech WER |
| --- | ---: | ---: | ---: |
| TinyASR English | 84.6% | 73.3% | — |
| TinyASR Kannada | 96.2% | 106.7% | 8.4% |
| Whisper base automatic | 111.5% | 186.7% | 107.2% |
| Whisper base fixed Kannada | 111.5% | 86.7% | 110.8% |

Insertions can push error rates above 100%. Whisper's Kannada CER was 100% on the Kannada read-speech and mixed groups in both modes. This configuration is unsuitable for integration. The official TinyASR Kannada pack remains a candidate for Kannada-only dictation. Mixed-language testing needs native speakers and a stronger multilingual candidate. No Android language mode was added.
