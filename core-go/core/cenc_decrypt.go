package core

import (
	"bytes"
	"crypto/aes"
	"crypto/cipher"
	"encoding/binary"
	"errors"
	"io"
	"sort"
)

type cencTrackInfo struct {
	perSampleIVSize byte
	constantIV      []byte
	wasEncrypted    bool
}

type cencSampleRange struct {
	offset uint64
	size   uint32
}

type cencSubsample struct {
	clear uint16
	enc   uint32
}

type cencSampleEntry struct {
	iv         [16]byte
	subsamples []cencSubsample
}

type mp4Box struct {
	start        int
	payloadStart int
	end          int
	boxType      string
}

func iterMP4Boxes(data []byte, start, end int) []mp4Box {
	if start < 0 {
		start = 0
	}
	if end > len(data) {
		end = len(data)
	}
	var boxes []mp4Box
	pos := start
	for pos+8 <= end {
		size32 := binary.BigEndian.Uint32(data[pos : pos+4])
		boxType := string(data[pos+4 : pos+8])
		header := 8
		boxSize := uint64(size32)
		if size32 == 1 {
			if pos+16 > end {
				break
			}
			boxSize = binary.BigEndian.Uint64(data[pos+8 : pos+16])
			header = 16
		} else if size32 == 0 {
			boxSize = uint64(end - pos)
		}
		if boxSize < uint64(header) || uint64(pos)+boxSize > uint64(end) {
			break
		}
		boxEnd := pos + int(boxSize)
		boxes = append(boxes, mp4Box{
			start:        pos,
			payloadStart: pos + header,
			end:          boxEnd,
			boxType:      boxType,
		})
		pos = boxEnd
	}
	return boxes
}

func setMP4BoxType(data []byte, box mp4Box, newType string) {
	if len(newType) == 4 && box.start+8 <= len(data) {
		copy(data[box.start+4:box.start+8], newType)
	}
}

// decryptCENCMp4 decrypts an ISO BMFF CENC (AES-128-CTR) MP4 buffer in-place.
// It transforms encv/enca -> original format (avc1/hvc1/mp4a), replaces sinf/pssh/senc/saiz/saio
// with "free" boxes of identical size (preserving all file offsets), and decrypts mdat samples.
func decryptCENCMp4(data []byte, key []byte) ([]byte, error) {
	if len(key) != aes.BlockSize {
		return data, errors.New("invalid CENC AES-128 key length")
	}
	block, err := aes.NewCipher(key)
	if err != nil {
		return data, err
	}

	tracks := map[uint32]*cencTrackInfo{}
	topBoxes := iterMP4Boxes(data, 0, len(data))

	// First pass: parse moov, unprotect stsd, strip pssh/sinf, and decrypt non-fragmented tracks if present.
	for _, box := range topBoxes {
		switch box.boxType {
		case "pssh":
			setMP4BoxType(data, box, "free")
		case "moov":
			if err := processCENCMoov(data, box, tracks, block); err != nil {
				return data, err
			}
		}
	}

	// Second pass: decrypt fragmented moof boxes.
	for _, box := range topBoxes {
		if box.boxType == "moof" {
			if err := processCENCMoof(data, box, tracks, block); err != nil {
				return data, err
			}
		}
	}

	return data, nil
}

func processCENCMoov(data []byte, moov mp4Box, tracks map[uint32]*cencTrackInfo, block cipher.Block) error {
	for _, child := range iterMP4Boxes(data, moov.payloadStart, moov.end) {
		switch child.boxType {
		case "pssh":
			setMP4BoxType(data, child, "free")
		case "trak":
			if err := processCENCTrak(data, child, tracks, block); err != nil {
				return err
			}
		}
	}
	return nil
}

func processCENCTrak(data []byte, trak mp4Box, tracks map[uint32]*cencTrackInfo, block cipher.Block) error {
	var trackID uint32
	var mdiaBox mp4Box
	var trakSenc *mp4Box
	var trakSaiz *mp4Box
	var trakSaio *mp4Box

	for _, child := range iterMP4Boxes(data, trak.payloadStart, trak.end) {
		switch child.boxType {
		case "tkhd":
			if child.payloadStart+24 <= child.end {
				ver := data[child.payloadStart]
				if ver == 0 && child.payloadStart+16 <= child.end {
					trackID = binary.BigEndian.Uint32(data[child.payloadStart+12 : child.payloadStart+16])
				} else if ver == 1 && child.payloadStart+24 <= child.end {
					trackID = binary.BigEndian.Uint32(data[child.payloadStart+20 : child.payloadStart+24])
				}
			}
		case "mdia":
			mdiaBox = child
		case "senc":
			b := child
			trakSenc = &b
		case "saiz":
			b := child
			trakSaiz = &b
		case "saio":
			b := child
			trakSaio = &b
		}
	}

	info := &cencTrackInfo{perSampleIVSize: 8}
	if trackID != 0 {
		tracks[trackID] = info
	}
	if mdiaBox.end == 0 {
		return nil
	}

	var minfBox mp4Box
	for _, child := range iterMP4Boxes(data, mdiaBox.payloadStart, mdiaBox.end) {
		if child.boxType == "minf" {
			minfBox = child
			break
		}
	}
	if minfBox.end == 0 {
		return nil
	}

	var stblBox mp4Box
	for _, child := range iterMP4Boxes(data, minfBox.payloadStart, minfBox.end) {
		if child.boxType == "stbl" {
			stblBox = child
			break
		}
	}
	if stblBox.end == 0 {
		return nil
	}

	var stszBox, stscBox, stcoBox, co64Box, stblSenc, stblSaiz, stblSaio *mp4Box
	for _, child := range iterMP4Boxes(data, stblBox.payloadStart, stblBox.end) {
		switch child.boxType {
		case "stsd":
			processCENCStsd(data, child, info)
		case "stsz":
			b := child
			stszBox = &b
		case "stsc":
			b := child
			stscBox = &b
		case "stco":
			b := child
			stcoBox = &b
		case "co64":
			b := child
			co64Box = &b
		case "senc":
			b := child
			stblSenc = &b
		case "saiz":
			b := child
			stblSaiz = &b
		case "saio":
			b := child
			stblSaio = &b
		}
	}

	sencBox := stblSenc
	if sencBox == nil {
		sencBox = trakSenc
	}
	saizBox := stblSaiz
	if saizBox == nil {
		saizBox = trakSaiz
	}
	saioBox := stblSaio
	if saioBox == nil {
		saioBox = trakSaio
	}

	if info.wasEncrypted && stszBox != nil && stscBox != nil && (stcoBox != nil || co64Box != nil) {
		samples := parseNonFragSamples(data, stszBox, stscBox, stcoBox, co64Box)
		if len(samples) > 0 {
			var entries []cencSampleEntry
			if sencBox != nil {
				entries = parseSencBox(data, *sencBox, info.perSampleIVSize, info.constantIV)
			} else if saizBox != nil && saioBox != nil {
				entries = parseSaizSaioEntries(data, *saizBox, *saioBox, info.perSampleIVSize, info.constantIV)
			}
			decryptSampleList(data, samples, entries, block)
		}
	}

	if sencBox != nil {
		setMP4BoxType(data, *sencBox, "free")
	}
	if saizBox != nil {
		setMP4BoxType(data, *saizBox, "free")
	}
	if saioBox != nil {
		setMP4BoxType(data, *saioBox, "free")
	}
	return nil
}

func processCENCStsd(data []byte, stsd mp4Box, info *cencTrackInfo) {
	if stsd.payloadStart+8 > stsd.end {
		return
	}
	entryCount := binary.BigEndian.Uint32(data[stsd.payloadStart+4 : stsd.payloadStart+8])
	entries := iterMP4Boxes(data, stsd.payloadStart+8, stsd.end)
	for i, entry := range entries {
		if uint32(i) >= entryCount {
			break
		}
		var childStart int
		var defaultFmt string
		switch entry.boxType {
		case "encv":
			childStart = entry.payloadStart + 78
			defaultFmt = "avc1"
		case "enca":
			childStart = entry.payloadStart + 28
			defaultFmt = "mp4a"
		default:
			continue
		}
		if childStart >= entry.end {
			continue
		}
		info.wasEncrypted = true
		origFmt := defaultFmt
		for _, child := range iterMP4Boxes(data, childStart, entry.end) {
			if child.boxType == "sinf" {
				if parsedFmt := parseSinfBox(data, child, info); parsedFmt != "" {
					origFmt = parsedFmt
				}
				setMP4BoxType(data, child, "free")
			}
		}
		setMP4BoxType(data, entry, origFmt)
	}
}

func parseSinfBox(data []byte, sinf mp4Box, info *cencTrackInfo) string {
	origFmt := ""
	for _, child := range iterMP4Boxes(data, sinf.payloadStart, sinf.end) {
		switch child.boxType {
		case "frma":
			if child.payloadStart+4 <= child.end {
				origFmt = string(data[child.payloadStart : child.payloadStart+4])
			}
		case "schi":
			for _, schiChild := range iterMP4Boxes(data, child.payloadStart, child.end) {
				if schiChild.boxType == "tenc" {
					parseTencBox(data, schiChild, info)
				}
			}
		}
	}
	return origFmt
}

func parseTencBox(data []byte, tenc mp4Box, info *cencTrackInfo) {
	// FullBox: 4B version+flags, 1B reserved, 1B crypt/skip, 1B isProtected, 1B perSampleIVSize, 16B KID
	p := tenc.payloadStart
	if p+24 > tenc.end {
		return
	}
	ivSize := data[p+7]
	info.perSampleIVSize = ivSize
	if ivSize == 0 && p+25 <= tenc.end {
		constLen := int(data[p+24])
		if p+25+constLen <= tenc.end {
			info.constantIV = append([]byte(nil), data[p+25:p+25+constLen]...)
		}
	}
}

func processCENCMoof(data []byte, moof mp4Box, tracks map[uint32]*cencTrackInfo, block cipher.Block) error {
	return processCENCMoofAt(data, moof, 0, tracks, block)
}

func processCENCMoofAt(data []byte, moof mp4Box, fileOffset uint64, tracks map[uint32]*cencTrackInfo, block cipher.Block) error {
	var prevTrafEnd uint64
	for _, child := range iterMP4Boxes(data, moof.payloadStart, moof.end) {
		if child.boxType != "traf" {
			continue
		}
		var trackID uint32
		baseOffset := fileOffset + uint64(moof.start)
		defaultSampleSize := uint32(0)
		var trunBoxes []mp4Box
		var sencBox, saizBox, saioBox *mp4Box

		for _, tc := range iterMP4Boxes(data, child.payloadStart, child.end) {
			switch tc.boxType {
			case "tfhd":
				p := tc.payloadStart
				if p+8 <= tc.end {
					flags := binary.BigEndian.Uint32(data[p:p+4]) & 0x00ffffff
					trackID = binary.BigEndian.Uint32(data[p+4 : p+8])
					c := p + 8
					if flags&0x000001 != 0 && c+8 <= tc.end {
						baseOffset = binary.BigEndian.Uint64(data[c : c+8])
						c += 8
					} else if flags&0x020000 == 0 && prevTrafEnd > 0 {
						baseOffset = prevTrafEnd
					}
					if flags&0x000002 != 0 {
						c += 4
					}
					if flags&0x000008 != 0 {
						c += 4
					}
					if flags&0x000010 != 0 && c+4 <= tc.end {
						defaultSampleSize = binary.BigEndian.Uint32(data[c : c+4])
					}
				}
			case "trun":
				trunBoxes = append(trunBoxes, tc)
			case "senc":
				b := tc
				sencBox = &b
			case "saiz":
				b := tc
				saizBox = &b
			case "saio":
				b := tc
				saioBox = &b
			}
		}

		var samples []cencSampleRange
		runPos := baseOffset
		for _, trun := range trunBoxes {
			p := trun.payloadStart
			if p+8 > trun.end {
				continue
			}
			flags := binary.BigEndian.Uint32(data[p:p+4]) & 0x00ffffff
			count := binary.BigEndian.Uint32(data[p+4 : p+8])
			c := p + 8
			if flags&0x000001 != 0 && c+4 <= trun.end {
				dataOff := int32(binary.BigEndian.Uint32(data[c : c+4]))
				runPos = uint64(int64(baseOffset) + int64(dataOff))
				c += 4
			}
			if flags&0x000004 != 0 {
				c += 4
			}
			for i := uint32(0); i < count; i++ {
				if flags&0x000100 != 0 {
					c += 4
				}
				sSize := defaultSampleSize
				if flags&0x000200 != 0 {
					if c+4 > trun.end {
						break
					}
					sSize = binary.BigEndian.Uint32(data[c : c+4])
					c += 4
				}
				if flags&0x000400 != 0 {
					c += 4
				}
				if flags&0x000800 != 0 {
					c += 4
				}
				samples = append(samples, cencSampleRange{offset: runPos, size: sSize})
				runPos += uint64(sSize)
			}
		}
		if runPos > prevTrafEnd {
			prevTrafEnd = runPos
		}

		info := tracks[trackID]
		ivSize := byte(8)
		var constIV []byte
		if info != nil {
			ivSize = info.perSampleIVSize
			constIV = info.constantIV
		}

		if len(samples) > 0 && (info == nil || info.wasEncrypted || sencBox != nil) {
			var entries []cencSampleEntry
			if sencBox != nil {
				entries = parseSencBox(data, *sencBox, ivSize, constIV)
			} else if saizBox != nil && saioBox != nil {
				entries = parseSaizSaioEntriesAt(data, *saizBox, *saioBox, fileOffset, ivSize, constIV)
			}
			decryptSampleListAt(data, samples, fileOffset, entries, block)
		}

		if sencBox != nil {
			setMP4BoxType(data, *sencBox, "free")
		}
		if saizBox != nil {
			setMP4BoxType(data, *saizBox, "free")
		}
		if saioBox != nil {
			setMP4BoxType(data, *saioBox, "free")
		}
	}
	return nil
}

func parseSencBox(data []byte, senc mp4Box, ivSize byte, constantIV []byte) []cencSampleEntry {
	p := senc.payloadStart
	if p+8 > senc.end {
		return nil
	}
	flags := binary.BigEndian.Uint32(data[p:p+4]) & 0x00ffffff
	useSubsamples := flags&0x000002 != 0
	count := binary.BigEndian.Uint32(data[p+4 : p+8])
	c := p + 8
	entries := make([]cencSampleEntry, 0, count)
	for i := uint32(0); i < count; i++ {
		var entry cencSampleEntry
		if ivSize > 0 {
			if c+int(ivSize) > senc.end {
				break
			}
			copy(entry.iv[:], data[c:c+int(ivSize)])
			c += int(ivSize)
		} else if len(constantIV) > 0 {
			copy(entry.iv[:], constantIV)
		}
		if useSubsamples {
			if c+2 > senc.end {
				break
			}
			subCount := binary.BigEndian.Uint16(data[c : c+2])
			c += 2
			entry.subsamples = make([]cencSubsample, 0, subCount)
			for j := uint16(0); j < subCount; j++ {
				if c+6 > senc.end {
					break
				}
				entry.subsamples = append(entry.subsamples, cencSubsample{
					clear: binary.BigEndian.Uint16(data[c : c+2]),
					enc:   binary.BigEndian.Uint32(data[c+2 : c+6]),
				})
				c += 6
			}
		}
		entries = append(entries, entry)
	}
	return entries
}

func parseSaizSaioEntries(data []byte, saiz, saio mp4Box, ivSize byte, constantIV []byte) []cencSampleEntry {
	return parseSaizSaioEntriesAt(data, saiz, saio, 0, ivSize, constantIV)
}

func parseSaizSaioEntriesAt(data []byte, saiz, saio mp4Box, fileOffset uint64, ivSize byte, constantIV []byte) []cencSampleEntry {
	sp := saio.payloadStart
	if sp+8 > saio.end {
		return nil
	}
	sVer := data[sp]
	sFlags := binary.BigEndian.Uint32(data[sp:sp+4]) & 0x00ffffff
	sc := sp + 4
	if sFlags&0x000001 != 0 {
		sc += 8
	}
	if sc+4 > saio.end {
		return nil
	}
	offsetCount := binary.BigEndian.Uint32(data[sc : sc+4])
	sc += 4
	if offsetCount == 0 {
		return nil
	}
	var auxOffset uint64
	if sVer == 0 && sc+4 <= saio.end {
		auxOffset = uint64(binary.BigEndian.Uint32(data[sc : sc+4]))
	} else if sVer == 1 && sc+8 <= saio.end {
		auxOffset = binary.BigEndian.Uint64(data[sc : sc+8])
	} else {
		return nil
	}

	zp := saiz.payloadStart
	if zp+9 > saiz.end {
		return nil
	}
	zFlags := binary.BigEndian.Uint32(data[zp:zp+4]) & 0x00ffffff
	zc := zp + 4
	if zFlags&0x000001 != 0 {
		zc += 8
	}
	if zc+5 > saiz.end {
		return nil
	}
	defaultInfoSize := data[zc]
	sampleCount := binary.BigEndian.Uint32(data[zc+1 : zc+5])
	zc += 5

	if auxOffset < fileOffset {
		return nil
	}
	pos := int(auxOffset - fileOffset)
	entries := make([]cencSampleEntry, 0, sampleCount)
	for i := uint32(0); i < sampleCount; i++ {
		infoSize := int(defaultInfoSize)
		if defaultInfoSize == 0 {
			if zc >= saiz.end {
				break
			}
			infoSize = int(data[zc])
			zc++
		}
		if pos+infoSize > len(data) {
			break
		}
		var entry cencSampleEntry
		end := pos + infoSize
		c := pos
		if ivSize > 0 && c+int(ivSize) <= end {
			copy(entry.iv[:], data[c:c+int(ivSize)])
			c += int(ivSize)
		} else if len(constantIV) > 0 {
			copy(entry.iv[:], constantIV)
		}
		if c+2 <= end {
			subCount := binary.BigEndian.Uint16(data[c : c+2])
			c += 2
			for j := uint16(0); j < subCount && c+6 <= end; j++ {
				entry.subsamples = append(entry.subsamples, cencSubsample{
					clear: binary.BigEndian.Uint16(data[c : c+2]),
					enc:   binary.BigEndian.Uint32(data[c+2 : c+6]),
				})
				c += 6
			}
		}
		entries = append(entries, entry)
		pos = end
	}
	return entries
}

func parseNonFragSamples(data []byte, stsz, stsc, stco, co64 *mp4Box) []cencSampleRange {
	// Parse stsz
	sp := stsz.payloadStart
	if sp+12 > stsz.end {
		return nil
	}
	defaultSize := binary.BigEndian.Uint32(data[sp+4 : sp+8])
	sampleCount := binary.BigEndian.Uint32(data[sp+8 : sp+12])
	if sampleCount == 0 {
		return nil
	}
	sizes := make([]uint32, sampleCount)
	if defaultSize != 0 {
		for i := range sizes {
			sizes[i] = defaultSize
		}
	} else {
		sc := sp + 12
		for i := uint32(0); i < sampleCount; i++ {
			if sc+4 > stsz.end {
				return nil
			}
			sizes[i] = binary.BigEndian.Uint32(data[sc : sc+4])
			sc += 4
		}
	}

	// Parse chunk offsets (stco or co64)
	var chunkOffsets []uint64
	if stco != nil && stco.payloadStart+8 <= stco.end {
		cnt := binary.BigEndian.Uint32(data[stco.payloadStart+4 : stco.payloadStart+8])
		c := stco.payloadStart + 8
		for i := uint32(0); i < cnt && c+4 <= stco.end; i++ {
			chunkOffsets = append(chunkOffsets, uint64(binary.BigEndian.Uint32(data[c:c+4])))
			c += 4
		}
	} else if co64 != nil && co64.payloadStart+8 <= co64.end {
		cnt := binary.BigEndian.Uint32(data[co64.payloadStart+4 : co64.payloadStart+8])
		c := co64.payloadStart + 8
		for i := uint32(0); i < cnt && c+8 <= co64.end; i++ {
			chunkOffsets = append(chunkOffsets, binary.BigEndian.Uint64(data[c:c+8]))
			c += 8
		}
	}
	if len(chunkOffsets) == 0 {
		return nil
	}

	// Parse stsc
	if stsc.payloadStart+8 > stsc.end {
		return nil
	}
	stscCount := binary.BigEndian.Uint32(data[stsc.payloadStart+4 : stsc.payloadStart+8])
	type stscRow struct {
		firstChunk      uint32
		samplesPerChunk uint32
	}
	rows := make([]stscRow, 0, stscCount)
	rc := stsc.payloadStart + 8
	for i := uint32(0); i < stscCount && rc+12 <= stsc.end; i++ {
		rows = append(rows, stscRow{
			firstChunk:      binary.BigEndian.Uint32(data[rc : rc+4]),
			samplesPerChunk: binary.BigEndian.Uint32(data[rc+4 : rc+8]),
		})
		rc += 12
	}
	if len(rows) == 0 {
		return nil
	}

	samples := make([]cencSampleRange, 0, len(sizes))
	sampleIdx := 0
	rowIdx := 0
	for chunkIdx := uint32(1); chunkIdx <= uint32(len(chunkOffsets)) && sampleIdx < len(sizes); chunkIdx++ {
		for rowIdx+1 < len(rows) && rows[rowIdx+1].firstChunk <= chunkIdx {
			rowIdx++
		}
		offset := chunkOffsets[chunkIdx-1]
		perChunk := rows[rowIdx].samplesPerChunk
		for k := uint32(0); k < perChunk && sampleIdx < len(sizes); k++ {
			sz := sizes[sampleIdx]
			samples = append(samples, cencSampleRange{offset: offset, size: sz})
			offset += uint64(sz)
			sampleIdx++
		}
	}
	return samples
}

func decryptSampleList(data []byte, samples []cencSampleRange, entries []cencSampleEntry, block cipher.Block) {
	decryptSampleListAt(data, samples, 0, entries, block)
}

func decryptSampleListAt(data []byte, samples []cencSampleRange, fileOffset uint64, entries []cencSampleEntry, block cipher.Block) {
	n := len(samples)
	if len(entries) < n {
		n = len(entries)
	}
	for i := 0; i < n; i++ {
		s := samples[i]
		if s.size == 0 || s.offset < fileOffset {
			continue
		}
		localOff := s.offset - fileOffset
		if localOff+uint64(s.size) > uint64(len(data)) {
			continue
		}
		sampleBytes := data[localOff : localOff+uint64(s.size)]
		entry := entries[i]
		stream := cipher.NewCTR(block, entry.iv[:])
		if len(entry.subsamples) == 0 {
			stream.XORKeyStream(sampleBytes, sampleBytes)
			continue
		}
		pos := 0
		for _, sub := range entry.subsamples {
			pos += int(sub.clear)
			if pos >= len(sampleBytes) {
				break
			}
			encEnd := pos + int(sub.enc)
			if encEnd > len(sampleBytes) {
				encEnd = len(sampleBytes)
			}
			if encEnd > pos {
				stream.XORKeyStream(sampleBytes[pos:encEnd], sampleBytes[pos:encEnd])
			}
			pos = encEnd
		}
	}
}


type cencScheduledSample struct {
	offset uint64
	size   uint32
	entry  cencSampleEntry
}

func decryptSingleSample(sampleBytes []byte, entry cencSampleEntry, block cipher.Block) {
	stream := cipher.NewCTR(block, entry.iv[:])
	if len(entry.subsamples) == 0 {
		stream.XORKeyStream(sampleBytes, sampleBytes)
		return
	}
	pos := 0
	for _, sub := range entry.subsamples {
		pos += int(sub.clear)
		if pos >= len(sampleBytes) {
			break
		}
		encEnd := pos + int(sub.enc)
		if encEnd > len(sampleBytes) {
			encEnd = len(sampleBytes)
		}
		if encEnd > pos {
			stream.XORKeyStream(sampleBytes[pos:encEnd], sampleBytes[pos:encEnd])
		}
		pos = encEnd
	}
}

func readMP4BoxHeader(r io.Reader) (string, []byte, uint64, bool, error) {
	var hdr [8]byte
	if _, err := io.ReadFull(r, hdr[:]); err != nil {
		return "", nil, 0, false, err
	}
	size32 := binary.BigEndian.Uint32(hdr[0:4])
	boxType := string(hdr[4:8])
	if size32 == 0 {
		return boxType, append([]byte(nil), hdr[:]...), 0, true, nil
	}
	if size32 == 1 {
		var ext [8]byte
		if _, err := io.ReadFull(r, ext[:]); err != nil {
			return "", nil, 0, false, err
		}
		boxSize := binary.BigEndian.Uint64(ext[:])
		if boxSize < 16 || boxSize > 256<<20 {
			return "", nil, 0, false, errors.New("invalid MP4 box size")
		}
		fullHdr := make([]byte, 16)
		copy(fullHdr[:8], hdr[:])
		copy(fullHdr[8:], ext[:])
		return boxType, fullHdr, boxSize - 16, false, nil
	}
	if size32 < 8 {
		return "", nil, 0, false, errors.New("invalid MP4 box size")
	}
	return boxType, append([]byte(nil), hdr[:]...), uint64(size32 - 8), false, nil
}

// prepareNonFragMoovForStreaming unprotects a non-fragmented moov in-place and extracts
// all encrypted sample schedules if their CENC auxiliary data lives inside moov.
func prepareNonFragMoovForStreaming(moov []byte, hdrLen int, moovFileStart uint64) ([]cencScheduledSample, bool) {
	var scheduled []cencScheduledSample
	for _, child := range iterMP4Boxes(moov, hdrLen, len(moov)) {
		if child.boxType == "pssh" {
			setMP4BoxType(moov, child, "free")
			continue
		}
		if child.boxType != "trak" {
			continue
		}
		var mdiaBox mp4Box
		var trakSenc, trakSaiz, trakSaio *mp4Box
		for _, tc := range iterMP4Boxes(moov, child.payloadStart, child.end) {
			switch tc.boxType {
			case "mdia":
				mdiaBox = tc
			case "senc":
				b := tc
				trakSenc = &b
			case "saiz":
				b := tc
				trakSaiz = &b
			case "saio":
				b := tc
				trakSaio = &b
			}
		}
		if mdiaBox.end == 0 {
			continue
		}
		var minfBox, stblBox mp4Box
		for _, mc := range iterMP4Boxes(moov, mdiaBox.payloadStart, mdiaBox.end) {
			if mc.boxType == "minf" {
				minfBox = mc
				break
			}
		}
		if minfBox.end == 0 {
			continue
		}
		for _, sc := range iterMP4Boxes(moov, minfBox.payloadStart, minfBox.end) {
			if sc.boxType == "stbl" {
				stblBox = sc
				break
			}
		}
		if stblBox.end == 0 {
			continue
		}

		info := &cencTrackInfo{perSampleIVSize: 8}
		var stszBox, stscBox, stcoBox, co64Box, stblSenc, stblSaiz, stblSaio *mp4Box
		for _, sb := range iterMP4Boxes(moov, stblBox.payloadStart, stblBox.end) {
			switch sb.boxType {
			case "stsd":
				processCENCStsd(moov, sb, info)
			case "stsz":
				b := sb
				stszBox = &b
			case "stsc":
				b := sb
				stscBox = &b
			case "stco":
				b := sb
				stcoBox = &b
			case "co64":
				b := sb
				co64Box = &b
			case "senc":
				b := sb
				stblSenc = &b
			case "saiz":
				b := sb
				stblSaiz = &b
			case "saio":
				b := sb
				stblSaio = &b
			}
		}
		sencBox := stblSenc
		if sencBox == nil {
			sencBox = trakSenc
		}
		saizBox := stblSaiz
		if saizBox == nil {
			saizBox = trakSaiz
		}
		saioBox := stblSaio
		if saioBox == nil {
			saioBox = trakSaio
		}

		if info.wasEncrypted && stszBox != nil && stscBox != nil && (stcoBox != nil || co64Box != nil) {
			samples := parseNonFragSamples(moov, stszBox, stscBox, stcoBox, co64Box)
			var entries []cencSampleEntry
			if sencBox != nil {
				entries = parseSencBox(moov, *sencBox, info.perSampleIVSize, info.constantIV)
			} else if saizBox != nil && saioBox != nil {
				entries = parseSaizSaioEntriesAt(moov, *saizBox, *saioBox, moovFileStart, info.perSampleIVSize, info.constantIV)
			}
			if len(samples) > 0 && len(entries) == 0 {
				// Auxiliary info lives outside moov (e.g. inside mdat) -> fall back to full buffer
				return nil, false
			}
			n := len(samples)
			if len(entries) < n {
				n = len(entries)
			}
			for i := 0; i < n; i++ {
				if samples[i].size > 0 {
					scheduled = append(scheduled, cencScheduledSample{
						offset: samples[i].offset,
						size:   samples[i].size,
						entry:  entries[i],
					})
				}
			}
		}

		if sencBox != nil {
			setMP4BoxType(moov, *sencBox, "free")
		}
		if saizBox != nil {
			setMP4BoxType(moov, *saizBox, "free")
		}
		if saioBox != nil {
			setMP4BoxType(moov, *saioBox, "free")
		}
	}
	sort.Slice(scheduled, func(i, j int) bool { return scheduled[i].offset < scheduled[j].offset })
	return scheduled, true
}

func readMP4Box(r io.Reader) (string, []byte, int, error) {
	var hdr [8]byte
	if _, err := io.ReadFull(r, hdr[:]); err != nil {
		return "", nil, 0, err
	}
	size32 := binary.BigEndian.Uint32(hdr[0:4])
	boxType := string(hdr[4:8])
	if size32 == 0 {
		rest, err := io.ReadAll(io.LimitReader(r, 256<<20))
		if err != nil {
			return "", nil, 0, err
		}
		raw := make([]byte, 8+len(rest))
		copy(raw[:8], hdr[:])
		copy(raw[8:], rest)
		return boxType, raw, 8, nil
	}
	var boxSize uint64
	var fullHdr []byte
	hdrLen := 8
	if size32 == 1 {
		var ext [8]byte
		if _, err := io.ReadFull(r, ext[:]); err != nil {
			return "", nil, 0, err
		}
		boxSize = binary.BigEndian.Uint64(ext[:])
		hdrLen = 16
		fullHdr = make([]byte, 16)
		copy(fullHdr[:8], hdr[:])
		copy(fullHdr[8:], ext[:])
	} else {
		boxSize = uint64(size32)
		fullHdr = hdr[:]
	}
	if boxSize < uint64(hdrLen) || boxSize > 256<<20 {
		return "", nil, 0, errors.New("invalid MP4 box size")
	}
	raw := make([]byte, int(boxSize))
	copy(raw[:hdrLen], fullHdr)
	if int(boxSize) > hdrLen {
		if _, err := io.ReadFull(r, raw[hdrLen:]); err != nil {
			return "", nil, 0, err
		}
	}
	return boxType, raw, hdrLen, nil
}

func moovHasMvex(moov []byte, hdrLen int) bool {
	for _, child := range iterMP4Boxes(moov, hdrLen, len(moov)) {
		if child.boxType == "mvex" {
			return true
		}
	}
	return false
}

// streamDecryptCENCMp4 decrypts both fragmented (moov+mvex+moof/mdat) and non-fragmented faststart
// (ftyp+moov+mdat) ISO BMFF CENC (AES-128-CTR) streams on the fly, invoking onChunk immediately after
// moov and every ~128KB of decrypted media so playback starts in milliseconds.
// Falls back to full-buffer decryptCENCMp4 only when mdat precedes moov or aux info lives outside moov.
func streamDecryptCENCMp4(r io.Reader, key []byte, onChunk func([]byte) error) ([]byte, error) {
	if len(key) != aes.BlockSize {
		return nil, errors.New("invalid CENC AES-128 key length")
	}
	block, err := aes.NewCipher(key)
	if err != nil {
		return nil, err
	}

	tracks := map[uint32]*cencTrackInfo{}
	var nonFragSamples []cencScheduledSample
	nonFragIdx := 0
	var fullBuf bytes.Buffer
	var pendingPrefix [][]byte
	pendingPrefixLen := uint64(0)
	seenMoov := false
	isNonFragStreaming := false

	emit := func(chunk []byte) error {
		if len(chunk) == 0 {
			return nil
		}
		fullBuf.Write(chunk)
		if onChunk != nil {
			return onChunk(chunk)
		}
		return nil
	}

	fallbackFull := func(first []byte) ([]byte, error) {
		var rawBuf bytes.Buffer
		for _, p := range pendingPrefix {
			rawBuf.Write(p)
		}
		pendingPrefix = nil
		rawBuf.Write(first)
		if _, err := io.Copy(&rawBuf, io.LimitReader(r, 256<<20)); err != nil {
			return nil, err
		}
		dec, err := decryptCENCMp4(rawBuf.Bytes(), key)
		if err != nil {
			return nil, err
		}
		if onChunk != nil {
			if err := onChunk(dec); err != nil {
				return nil, err
			}
		}
		return dec, nil
	}

	readPayload := func(hdr []byte, payloadLen uint64, toEOF bool) ([]byte, error) {
		if toEOF {
			rest, err := io.ReadAll(io.LimitReader(r, 256<<20))
			if err != nil {
				return nil, err
			}
			raw := make([]byte, len(hdr)+len(rest))
			copy(raw, hdr)
			copy(raw[len(hdr):], rest)
			return raw, nil
		}
		raw := make([]byte, len(hdr)+int(payloadLen))
		copy(raw, hdr)
		if payloadLen > 0 {
			if _, err := io.ReadFull(r, raw[len(hdr):]); err != nil {
				return nil, err
			}
		}
		return raw, nil
	}

	for {
		boxType, hdr, payloadLen, toEOF, err := readMP4BoxHeader(r)
		if err != nil {
			if errors.Is(err, io.EOF) {
				break
			}
			return nil, err
		}

		// Stream non-fragmented mdat directly without buffering the whole file in memory
		if boxType == "mdat" && seenMoov && isNonFragStreaming {
			if err := emit(hdr); err != nil {
				return nil, err
			}
			var mdatReader io.Reader = r
			var mdatEnd uint64
			if !toEOF {
				mdatReader = io.LimitReader(r, int64(payloadLen))
				mdatEnd = uint64(fullBuf.Len()) + payloadLen
			}
			const flushThreshold = 128 << 10
			var outChunk bytes.Buffer
			flushOut := func() error {
				if outChunk.Len() == 0 {
					return nil
				}
				err := emit(outChunk.Bytes())
				outChunk.Reset()
				return err
			}
			copyGap := func(gap uint64) error {
				buf := make([]byte, 32<<10)
				for gap > 0 {
					n := int(gap)
					if n > len(buf) {
						n = len(buf)
					}
					nr, rErr := io.ReadFull(mdatReader, buf[:n])
					if nr > 0 {
						outChunk.Write(buf[:nr])
						gap -= uint64(nr)
						if outChunk.Len() >= flushThreshold {
							if err := flushOut(); err != nil {
								return err
							}
						}
					}
					if rErr != nil {
						return rErr
					}
				}
				return nil
			}
			for nonFragIdx < len(nonFragSamples) {
				s := nonFragSamples[nonFragIdx]
				curPos := uint64(fullBuf.Len() + outChunk.Len())
				if !toEOF && s.offset >= mdatEnd {
					break
				}
				if s.offset < curPos {
					nonFragIdx++
					continue
				}
				if s.offset > curPos {
					if err := copyGap(s.offset - curPos); err != nil {
						if errors.Is(err, io.EOF) {
							break
						}
						return nil, err
					}
				}
				sampleBuf := make([]byte, int(s.size))
				if _, rErr := io.ReadFull(mdatReader, sampleBuf); rErr != nil {
					return nil, rErr
				}
				decryptSingleSample(sampleBuf, s.entry, block)
				outChunk.Write(sampleBuf)
				nonFragIdx++
				if outChunk.Len() >= flushThreshold {
					if err := flushOut(); err != nil {
						return nil, err
					}
				}
			}
			if err := flushOut(); err != nil {
				return nil, err
			}
			// Stream any trailing bytes of mdat
			tailBuf := make([]byte, 64<<10)
			for {
				nr, rErr := mdatReader.Read(tailBuf)
				if nr > 0 {
					if err := emit(tailBuf[:nr]); err != nil {
						return nil, err
					}
				}
				if rErr != nil {
					if errors.Is(rErr, io.EOF) {
						break
					}
					return nil, rErr
				}
			}
			continue
		}

		// If mdat arrives before moov, fall back to full-buffer decrypt
		if boxType == "mdat" && !seenMoov {
			raw, pErr := readPayload(hdr, payloadLen, toEOF)
			if pErr != nil {
				return nil, pErr
			}
			return fallbackFull(raw)
		}

		raw, pErr := readPayload(hdr, payloadLen, toEOF)
		if pErr != nil {
			return nil, pErr
		}
		hdrLen := len(hdr)

		switch boxType {
		case "pssh":
			copy(raw[4:8], "free")
			if seenMoov {
				if err := emit(raw); err != nil {
					return nil, err
				}
			} else {
				pendingPrefix = append(pendingPrefix, raw)
				pendingPrefixLen += uint64(len(raw))
			}

		case "moov":
			if !seenMoov && !moovHasMvex(raw, hdrLen) {
				moovCopy := append([]byte(nil), raw...)
				scheduled, ok := prepareNonFragMoovForStreaming(moovCopy, hdrLen, pendingPrefixLen)
				if !ok {
					return fallbackFull(raw)
				}
				nonFragSamples = scheduled
				isNonFragStreaming = true
				seenMoov = true
				for _, p := range pendingPrefix {
					if err := emit(p); err != nil {
						return nil, err
					}
				}
				pendingPrefix = nil
				if err := emit(moovCopy); err != nil {
					return nil, err
				}
				continue
			}
			if err := processCENCMoov(raw, mp4Box{start: 0, payloadStart: hdrLen, end: len(raw), boxType: "moov"}, tracks, block); err != nil {
				return nil, err
			}
			seenMoov = true
			for _, p := range pendingPrefix {
				if err := emit(p); err != nil {
					return nil, err
				}
			}
			pendingPrefix = nil
			if err := emit(raw); err != nil {
				return nil, err
			}

		case "moof":
			if !seenMoov {
				return fallbackFull(raw)
			}
			fragOffset := uint64(fullBuf.Len())
			moofBox := mp4Box{start: 0, payloadStart: hdrLen, end: len(raw), boxType: "moof"}
			var fragBuf bytes.Buffer
			fragBuf.Write(raw)
			for {
				nextType, nextRaw, _, nextErr := readMP4Box(r)
				if nextErr != nil {
					if errors.Is(nextErr, io.EOF) {
						break
					}
					return nil, nextErr
				}
				if nextType == "pssh" {
					copy(nextRaw[4:8], "free")
				}
				fragBuf.Write(nextRaw)
				if nextType == "mdat" {
					break
				}
			}
			fragBytes := fragBuf.Bytes()
			if err := processCENCMoofAt(fragBytes, moofBox, fragOffset, tracks, block); err != nil {
				return nil, err
			}
			if err := emit(fragBytes); err != nil {
				return nil, err
			}

		default:
			if seenMoov {
				if err := emit(raw); err != nil {
					return nil, err
				}
			} else {
				pendingPrefix = append(pendingPrefix, raw)
				pendingPrefixLen += uint64(len(raw))
			}
		}
	}

	if !seenMoov && len(pendingPrefix) > 0 {
		for _, p := range pendingPrefix {
			if err := emit(p); err != nil {
				return nil, err
			}
		}
	}
	return fullBuf.Bytes(), nil
}
