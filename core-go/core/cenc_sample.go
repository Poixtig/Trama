package core

import (
	"crypto/aes"
	"crypto/cipher"
	"encoding/binary"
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

