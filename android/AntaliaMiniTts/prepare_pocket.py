#!/usr/bin/env python3
"""Stage unchanged Pocket Turkish ONNX graphs and six published voices."""
import hashlib,json,pathlib,sys,tarfile,shutil,wave
import numpy as np
import onnxruntime as ort
from huggingface_hub import hf_hub_download
REPO="optimotion/suzi-voice-packs"
ARCHIVE="pocket-tts-tr-v1.tar.gz"
DIGEST="ace851da355e01a6832244c2fe2ec182eb23517463b37f3551284f53fca513a3"
VOICES=[f"{gender}_{i}" for gender in ("male","female") for i in range(1,4)]
GRAPHS=["mimi_encoder.onnx","text_conditioner.onnx","flow_lm_main_int8.onnx","flow_lm_flow_int8.onnx","mimi_decoder.onnx"]
def sha(p):
    with p.open("rb") as f:return hashlib.file_digest(f,"sha256").hexdigest()
def main(dest):
    archive=pathlib.Path(hf_hub_download(REPO,ARCHIVE))
    assert sha(archive)==DIGEST
    expected=set(GRAPHS+["bundle.json","tokenizer.model","bos_before_voice.npy","ATTRIBUTION.txt"]+["voices/"+x+".wav" for x in VOICES])
    dest.mkdir(parents=True,exist_ok=True);seen=set()
    with tarfile.open(archive,"r:gz") as t:
        members=t.getmembers()
        assert len(members)<500 and sum(m.size for m in members)<500_000_000
        for m in members:
            p=pathlib.PurePosixPath(m.name)
            assert not p.is_absolute() and ".." not in p.parts and (m.isfile() or m.isdir())
            name=str(p)
            if m.isdir() or name not in expected:continue
            assert name not in seen;seen.add(name)
            out=dest/name;out.parent.mkdir(parents=True,exist_ok=True)
            with t.extractfile(m) as src,out.open("wb") as dst:shutil.copyfileobj(src,dst)
    assert seen==expected,expected-seen
    meta=json.loads((dest/"bundle.json").read_text())
    assert meta["language"]=="turkish" and meta["sample_rate"]==24000
    assert meta["conditioning_dim"]==1024 and meta["latent_dim"]==32
    assert meta["insert_bos_before_voice"] and not meta["pad_with_spaces_for_short_inputs"]
    bos=np.load(dest/"bos_before_voice.npy",allow_pickle=False)
    assert bos.shape==(1,1,1024) and np.isfinite(bos).all()
    bos.astype("<f4").tofile(dest/"bos_before_voice.f32")
    opts=ort.SessionOptions();opts.intra_op_num_threads=2;opts.inter_op_num_threads=1
    contracts=[("mimi_encoder.onnx",["audio"],None),("text_conditioner.onnx",["token_ids"],None),("flow_lm_main_int8.onnx",["sequence","text_embeddings"],"flow_lm_state_manifest"),("flow_lm_flow_int8.onnx",["c","s","t","x"],None),("mimi_decoder.onnx",["latent"],"mimi_state_manifest")]
    for graph,inputs,key in contracts:
        sess=ort.InferenceSession(str(dest/graph),sess_options=opts,providers=["CPUExecutionProvider"])
        actual=sess.get_inputs()
        assert [v.name for v in actual]==inputs+([v["input_name"] for v in meta[key]] if key else []),graph
        if key:
            entries=meta[key]
            assert [v.name for v in sess.get_outputs()][2 if key=="flow_lm_state_manifest" else 1:]==[e["output_name"] for e in entries]
            for v,e in zip(actual[len(inputs):],entries):
                assert len(v.shape)==len(e["shape"]) and all(not isinstance(d,int) or d==want for d,want in zip(v.shape,e["shape"])),(graph,v.name,v.shape,e["shape"])
        del sess
    for voice in VOICES:
        with wave.open(str(dest/"voices"/(voice+".wav"))) as w:assert w.getframerate()==24000 and w.getnchannels()==1 and w.getsampwidth()==2
    for name in ("POCKET_LICENSE","SONIC_LICENSE","SONIC_NOTICE"):
        shutil.copyfile(pathlib.Path(__file__).parent/"app/src/main/cpp"/name,dest/name)
    manifest={"source":REPO,"archive_sha256":DIGEST,"sample_rate":24000,"voices":VOICES,"precision":"INT8 main/flow, FP32 decoder/encoder/text","sha256":{str(p.relative_to(dest)):sha(p) for p in sorted(dest.rglob("*")) if p.is_file() and p.name!="manifest.json"}}
    (dest/"manifest.json").write_text(json.dumps(manifest,indent=2)+"\n")
    print("Pocket assets verified",sum(p.stat().st_size for p in dest.rglob("*") if p.is_file()))
if __name__=="__main__":main(pathlib.Path(sys.argv[1]))
