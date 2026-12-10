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
