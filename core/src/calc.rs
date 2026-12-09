//! Arithmetic for the palette: + - * / % ^, parentheses, decimals with . or ,
//! A leading "=" forces it; otherwise the input needs an operator and only calculator characters.

#[uniffi::export]
pub fn calculate(expr: String) -> Option<String> {
    let t = expr.trim();
    let forced = t.starts_with('=');
    let s: String = t.trim_start_matches('=').replace(',', ".").replace('×', "*").replace('÷', "/");
    if !s.chars().any(|c| c.is_ascii_digit()) || !s.chars().all(|c| c.is_ascii_digit() || " .+-*/^%()".contains(c)) {
        return None;
    }
    let body = s.trim().trim_start_matches('-');
    if !forced && !body.chars().any(|c| "+-*/^%".contains(c)) {
        return None;
    }
    let mut p = Parser { b: s.as_bytes(), i: 0 };
    let v = p.expr()?;
    p.ws();
    if p.i != p.b.len() || !v.is_finite() {
        return None;
    }
    Some(format(v))
}

fn format(v: f64) -> String {
    if (v - v.round()).abs() < 1e-9 && v.abs() < 1e15 {
        return format!("{}", v.round() as i64);
    }
    let s = format!("{:.10}", v);
    s.trim_end_matches('0').trim_end_matches('.').to_string()
}

struct Parser<'a> {
    b: &'a [u8],
    i: usize,
}

impl Parser<'_> {
    fn ws(&mut self) {
        while self.i < self.b.len() && self.b[self.i] == b' ' {
            self.i += 1;
        }
    }
    fn eat(&mut self, c: u8) -> bool {
        self.ws();
        if self.b.get(self.i) == Some(&c) {
            self.i += 1;
            true
        } else {
            false
        }
    }
    fn expr(&mut self) -> Option<f64> {
        let mut v = self.term()?;
        loop {
            if self.eat(b'+') {
                v += self.term()?;
            } else if self.eat(b'-') {
                v -= self.term()?;
            } else {
                return Some(v);
            }
        }
    }
    fn term(&mut self) -> Option<f64> {
        let mut v = self.power()?;
        loop {
            if self.eat(b'*') {
                v *= self.power()?;
            } else if self.eat(b'/') {
                v /= self.power()?;
            } else if self.eat(b'%') {
                v %= self.power()?;
            } else {
                return Some(v);
            }
        }
    }
    fn power(&mut self) -> Option<f64> {
        let base = self.unary()?;
        if self.eat(b'^') {
            return Some(base.powf(self.power()?));
        }
        Some(base)
    }
    fn unary(&mut self) -> Option<f64> {
        if self.eat(b'-') {
            return Some(-self.unary()?);
        }
        if self.eat(b'(') {
            let v = self.expr()?;
            return self.eat(b')').then_some(v);
        }
        self.ws();
        let start = self.i;
        while self.i < self.b.len() && (self.b[self.i].is_ascii_digit() || self.b[self.i] == b'.') {
            self.i += 1;
        }
        std::str::from_utf8(&self.b[start..self.i]).ok()?.parse().ok()
    }
}

#[cfg(test)]
mod tests {
    use super::calculate as c;
    fn s(x: &str) -> Option<String> {
        c(x.into())
    }
    #[test]
    fn arithmetic() {
        assert_eq!(s("24*7").as_deref(), Some("168"));
        assert_eq!(s("= 2^10").as_deref(), Some("1024"));
        assert_eq!(s("(1+2)*3 - 4/8").as_deref(), Some("8.5"));
        assert_eq!(s("19,99*3").as_deref(), Some("59.97"));
        assert_eq!(s("-3+5").as_deref(), Some("2"));
        assert_eq!(s("= 42").as_deref(), Some("42"));
    }
    #[test]
    fn not_math() {
        assert_eq!(s("spotify"), None);
        assert_eq!(s("42"), None);
        assert_eq!(s("06 12 34"), None);
        assert_eq!(s("1/0"), None);
        assert_eq!(s("2*("), None);
    }
}
