package core

import (
	"bytes"
	"crypto/aes"
	"crypto/cipher"
	"encoding/binary"
	"testing"
)

func makeTestBox(boxType string, payload []byte) []byte {
	out := make([]byte, 8+len(payload))
	binary.BigEndian.PutUint32(out[0:4], uint32(len(out)))
	copy(out[4:8], boxType)
	copy(out[8:], payload)
	return out
}

func makeTestFullBox(boxType string, version byte, flags uint32, payload []byte) []byte {
	full := make([]byte, 4+len(payload))
	binary.BigEndian.PutUint32(full[0:4], (uint32(version)<<24)|(flags&0x00ffffff))
	copy(full[4:], payload)
	return makeTestBox(boxType, full)
}

func TestDecryptCENCMp4Fragmented(t *testing.T) {
	key := []byte("0123456789abcdef")
	block, err := aes.NewCipher(key)
	if err != nil {
		t.Fatal(err)
	}
	iv8 := []byte{1, 2, 3, 4, 5, 6, 7, 8}
	var iv16 [16]byte
	copy(iv16[:], iv8)

	plainSample := []byte("CLEAR_HDR_000000SECRET_NAL_PAYLOAD_DATA_12345678")
	encryptedSample := append([]byte(nil), plainSample...)
	stream := cipher.NewCTR(block, iv16[:])
	// Clear 16 bytes, encrypted remaining 32 bytes
	stream.XORKeyStream(encryptedSample[16:], encryptedSample[16:])

	// Build minimal moov with tkhd(trackID=1) + stsd(encv -> sinf(frma=avc1, schi->tenc(ivSize=8)))
	tkhdPayload := make([]byte, 20)
	binary.BigEndian.PutUint32(tkhdPayload[12:16], 1)
	tkhd := makeTestBox("tkhd", tkhdPayload)

	tencPayload := make([]byte, 20) // after 4B version+flags: 1+1+1+1+16 = 20
	tencPayload[2] = 1             // isProtected
	tencPayload[3] = 8             // perSampleIVSize
	tenc := makeTestFullBox("tenc", 0, 0, tencPayload)
	schi := makeTestBox("schi", tenc)
	frma := makeTestBox("frma", []byte("avc1"))
	sinf := makeTestBox("sinf", append(frma, schi...))

	encvHeader := make([]byte, 78)
	encv := makeTestBox("encv", append(encvHeader, sinf...))
	stsdPayload := make([]byte, 4)
	binary.BigEndian.PutUint32(stsdPayload, 1)
	stsd := makeTestFullBox("stsd", 0, 0, append(stsdPayload, encv...))
	stbl := makeTestBox("stbl", stsd)
	minf := makeTestBox("minf", stbl)
	mdia := makeTestBox("mdia", minf)
	trak := makeTestBox("trak", append(tkhd, mdia...))
	pssh := makeTestFullBox("pssh", 0, 0, make([]byte, 16))
	moov := makeTestBox("moov", append(pssh, trak...))

	// Build moof with tfhd(trackID=1, default-base-is-moof), trun(data_offset + sample_size), senc(iv8 + subsample)
	tfhd := makeTestFullBox("tfhd", 0, 0x020000, []byte{0, 0, 0, 1})
	var sencBuf bytes.Buffer
	sencCount := make([]byte, 4)
	binary.BigEndian.PutUint32(sencCount, 1)
	sencBuf.Write(sencCount)
	sencBuf.Write(iv8)
	_ = binary.Write(&sencBuf, binary.BigEndian, uint16(1))  // subsample count
	_ = binary.Write(&sencBuf, binary.BigEndian, uint16(16)) // clear
	_ = binary.Write(&sencBuf, binary.BigEndian, uint32(len(plainSample)-16))
	senc := makeTestFullBox("senc", 0, 0x000002, sencBuf.Bytes())

	// Placeholder trun to compute moof size
	trunPayload := make([]byte, 12) // count(4) + data_offset(4) + sample_size(4)
	binary.BigEndian.PutUint32(trunPayload[0:4], 1)
	binary.BigEndian.PutUint32(trunPayload[8:12], uint32(len(plainSample)))
	trunStub := makeTestFullBox("trun", 0, 0x000201, trunPayload)
	trafStub := makeTestBox("traf", append(append(tfhd, trunStub...), senc...))
	moofSize := 8 + len(trafStub)
	// mdat header is 8 bytes after moof
	binary.BigEndian.PutUint32(trunPayload[4:8], uint32(moofSize+8))
	trun := makeTestFullBox("trun", 0, 0x000201, trunPayload)
	traf := makeTestBox("traf", append(append(tfhd, trun...), senc...))
	moof := makeTestBox("moof", traf)
	mdat := makeTestBox("mdat", encryptedSample)

	mp4 := append(append([]byte{}, moov...), append(moof, mdat...)...)
	out, err := decryptCENCMp4(mp4, key)
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Contains(out, []byte("avc1")) || bytes.Contains(out, []byte("encv")) {
		t.Fatalf("expected encv to be replaced with avc1")
	}
	if bytes.Contains(out, []byte("sinf")) || bytes.Contains(out, []byte("pssh")) || bytes.Contains(out, []byte("senc")) {
		t.Fatalf("expected sinf/pssh/senc boxes to be replaced with free")
	}
	gotSample := out[len(moov)+len(moof)+8:]
	if !bytes.Equal(gotSample, plainSample) {
		t.Fatalf("decrypted sample mismatch:\n got: %q\nwant: %q", gotSample, plainSample)
	}
}

func TestStreamDecryptCENCMp4Fragmented(t *testing.T) {
	key := []byte("0123456789abcdef")
	block, err := aes.NewCipher(key)
	if err != nil {
		t.Fatal(err)
	}
	iv8 := []byte{1, 2, 3, 4, 5, 6, 7, 8}
	var iv16 [16]byte
	copy(iv16[:], iv8)

	plainSample := []byte("CLEAR_HDR_000000SECRET_NAL_PAYLOAD_DATA_12345678")
	encryptedSample := append([]byte(nil), plainSample...)
	cipher.NewCTR(block, iv16[:]).XORKeyStream(encryptedSample[16:], encryptedSample[16:])

	tkhdPayload := make([]byte, 20)
	binary.BigEndian.PutUint32(tkhdPayload[12:16], 1)
	tkhd := makeTestBox("tkhd", tkhdPayload)
	tencPayload := make([]byte, 20)
	tencPayload[2] = 1
	tencPayload[3] = 8
	tenc := makeTestFullBox("tenc", 0, 0, tencPayload)
	sinf := makeTestBox("sinf", append(makeTestBox("frma", []byte("avc1")), makeTestBox("schi", tenc)...))
	encv := makeTestBox("encv", append(make([]byte, 78), sinf...))
	stsdPayload := make([]byte, 4)
	binary.BigEndian.PutUint32(stsdPayload, 1)
	stsd := makeTestFullBox("stsd", 0, 0, append(stsdPayload, encv...))
	trak := makeTestBox("trak", append(tkhd, makeTestBox("mdia", makeTestBox("minf", makeTestBox("stbl", stsd)))...))
	mvex := makeTestBox("mvex", make([]byte, 8))
	moov := makeTestBox("moov", append(trak, mvex...))

	tfhd := makeTestFullBox("tfhd", 0, 0x020000, []byte{0, 0, 0, 1})
	var sencBuf bytes.Buffer
	sencCount := make([]byte, 4)
	binary.BigEndian.PutUint32(sencCount, 1)
	sencBuf.Write(sencCount)
	sencBuf.Write(iv8)
	_ = binary.Write(&sencBuf, binary.BigEndian, uint16(1))
	_ = binary.Write(&sencBuf, binary.BigEndian, uint16(16))
	_ = binary.Write(&sencBuf, binary.BigEndian, uint32(len(plainSample)-16))
	senc := makeTestFullBox("senc", 0, 0x000002, sencBuf.Bytes())

	trunPayload := make([]byte, 12)
	binary.BigEndian.PutUint32(trunPayload[0:4], 1)
	binary.BigEndian.PutUint32(trunPayload[8:12], uint32(len(plainSample)))
	trunStub := makeTestFullBox("trun", 0, 0x000201, trunPayload)
	moofSize := 8 + len(makeTestBox("traf", append(append(tfhd, trunStub...), senc...)))
	binary.BigEndian.PutUint32(trunPayload[4:8], uint32(moofSize+8))
	trun := makeTestFullBox("trun", 0, 0x000201, trunPayload)
	moof := makeTestBox("moof", makeTestBox("traf", append(append(tfhd, trun...), senc...)))
	mdat := makeTestBox("mdat", encryptedSample)

	mp4 := append(append([]byte{}, moov...), append(moof, mdat...)...)
	var chunks [][]byte
	out, err := streamDecryptCENCMp4(bytes.NewReader(mp4), key, func(chunk []byte) error {
		chunks = append(chunks, append([]byte(nil), chunk...))
		return nil
	})
	if err != nil {
		t.Fatal(err)
	}
	if len(chunks) < 2 {
		t.Fatalf("expected >= 2 streamed chunks (moov + moof/mdat), got %d", len(chunks))
	}
	gotSample := out[len(moov)+len(moof)+8:]
	if !bytes.Equal(gotSample, plainSample) {
		t.Fatalf("stream decrypted sample mismatch")
	}
}
