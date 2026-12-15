//! FNV-1a (Fowler–Noll–Vo) hashes, 32 to 1024 bits.
//!
//! FNV is a fast, simple, non-cryptographic hash. For each input byte:
//! `hash = (hash ^ byte) * prime (mod 2^bits)`. The digest is written
//! big-endian, which is how FNV values are conventionally printed.
//!
//! Primes have the form `2^e + 2^8 + b`, so the wide variants multiply with two
//! shifts and one small multiplication instead of a full big-number product.

/// FNV-1a, 32 bits.
#[derive(Clone)]
pub(crate) struct Fnv32(u32);

impl Fnv32 {
    const OFFSET: u32 = 0x811c9dc5;
    const PRIME: u32 = 0x1000193;

    pub(crate) fn new() -> Self {
        Fnv32(Self::OFFSET)
    }

    pub(crate) fn update(&mut self, data: &[u8]) {
        let mut h = self.0;
        for &b in data {
            h = (h ^ u32::from(b)).wrapping_mul(Self::PRIME);
        }
        self.0 = h;
    }

    pub(crate) fn finalize(self) -> Vec<u8> {
        self.0.to_be_bytes().to_vec()
    }
}

/// FNV-1a, 64 bits.
#[derive(Clone)]
pub(crate) struct Fnv64(u64);

impl Fnv64 {
    const OFFSET: u64 = 0xcbf29ce484222325;
    const PRIME: u64 = 0x100000001b3;

    pub(crate) fn new() -> Self {
        Fnv64(Self::OFFSET)
    }

    pub(crate) fn update(&mut self, data: &[u8]) {
        let mut h = self.0;
        for &b in data {
            h = (h ^ u64::from(b)).wrapping_mul(Self::PRIME);
        }
        self.0 = h;
    }

    pub(crate) fn finalize(self) -> Vec<u8> {
        self.0.to_be_bytes().to_vec()
    }
}

/// FNV-1a with `N * 64` bits (`N` 64-bit limbs, least significant first).
///
/// The prime is `2^E + 2^8 + B` with `B < 256`. `E` and `B` are const
/// parameters so the compiler sees every shift distance and unrolls the
/// per-byte step into straight-line code.
#[derive(Clone)]
pub(crate) struct FnvWide<const N: usize, const E: u32, const B: u64> {
    h: [u64; N],
}

impl<const N: usize, const E: u32, const B: u64> FnvWide<N, E, B> {
    pub(crate) fn new(offset: [u64; N]) -> Self {
        FnvWide { h: offset }
    }

    pub(crate) fn update(&mut self, data: &[u8]) {
        let mut h = self.h;
        for &b in data {
            h[0] ^= u64::from(b);
            h = Self::times_prime(&h);
        }
        self.h = h;
    }

    /// `h * (2^E + 2^8 + B) mod 2^(64 * N)`.
    ///
    /// `2^8 + B` is a small constant, so `h * 2^8 + h * B` is one multiplication
    /// by `K = 256 + B`. Limb `i` of the product is `h[i] * K + (h << E)[i]`
    /// plus the carry from limb `i - 1`. Those terms depend only on `h`, so the
    /// compiler can compute them side by side; only the carry add is serial.
    #[inline(always)]
    fn times_prime(h: &[u64; N]) -> [u64; N] {
        const { assert!(B < 256) };
        let k = u128::from(256 + B);
        let words = (E / 64) as usize;
        let bits = E % 64;
        let mut out = [0u64; N];
        let mut carry = 0u128;
        for i in 0..N {
            let mut sum = u128::from(h[i]) * k + carry;
            if i >= words {
                let src = i - words;
                sum += u128::from(h[src] << bits);
                if bits > 0 && src > 0 {
                    sum += u128::from(h[src - 1] >> (64 - bits));
                }
            }
            out[i] = sum as u64;
            carry = sum >> 64;
        }
        out
    }

    pub(crate) fn finalize(self) -> Vec<u8> {
        self.h.iter().rev().flat_map(|l| l.to_be_bytes()).collect()
    }
}

pub(crate) type Fnv128 = FnvWide<2, 88, 0x3b>;
pub(crate) type Fnv256 = FnvWide<4, 168, 0x63>;
pub(crate) type Fnv512 = FnvWide<8, 344, 0x57>;
pub(crate) type Fnv1024 = FnvWide<16, 680, 0x8d>;

pub(crate) const FNV128_OFFSET: [u64; 2] = [0x62b821756295c58d, 0x6c62272e07bb0142];
pub(crate) const FNV256_OFFSET: [u64; 4] = [
    0x1023b4c8caee0535,
    0xc8b1536847b6bbb3,
    0x2d98c384c4e576cc,
    0xdd268dbcaac55036,
];
pub(crate) const FNV512_OFFSET: [u64; 8] = [
    0xac982aac4afe9fd9,
    0x182036415f56e34b,
    0x2ea79bc942dbe7ce,
    0xe948f68a34c192f6,
    0x0000000000000d21,
    0xac87d059c9000000,
    0xdca1e50f309990ac,
    0xb86db0b1171f4416,
];
pub(crate) const FNV1024_OFFSET: [u64; 16] = [
    0xaff4b16c71ee90b3,
    0x6bde8cc9c6a93b21,
    0x555f256cc005ae55,
    0xeb6e73802734510a,
    0x000000000004c6d7,
    0x0000000000000000,
    0x0000000000000000,
    0x0000000000000000,
    0x0000000000000000,
    0x0000000000000000,
    0x9a21d90000000000,
    0x6c3bf34eda3674da,
    0x4b29fc4223fdada1,
    0x32e56d5a591028b7,
    0x005f7a76758ecc4d,
    0x0000000000000000,
];
