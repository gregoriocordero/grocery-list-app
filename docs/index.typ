// Analytical index, shared by both manuals (imported with #import "index.typ": *).
// #idx and #see-also are invisible markers: metadata with a label in a zero-width box.
// The box keeps a marker placed before punctuation from adding a space.
// #analytical-index() queries the markers and prints the index in two columns.

// Marker for a subject. #idx("Term") or #idx("Term", "subentry").
#let idx(term, ..rest) = {
  let sub = if rest.pos().len() > 0 { rest.pos().at(0) } else { none }
  box(width: 0pt)[#metadata((term: term, sub: sub)) <idx>]
}

// Index line with no page: "Term, see Target".
#let see-also(term, target) = box(width: 0pt)[#metadata((term: term, target: target)) <idx-see>]

// Sort key: lower case, Italian accents removed.
#let fold(s) = {
  let t = lower(s)
  for (a, b) in (("à", "a"), ("á", "a"), ("è", "e"), ("é", "e"), ("ì", "i"), ("í", "i"), ("ò", "o"), ("ó", "o"), ("ù", "u"), ("ú", "u")) {
    t = t.replace(a, b)
  }
  t
}

#let page-links(pages) = pages.map(p => link(p.loc)[#p.page]).join(", ")

#let analytical-index() = context {
  let marks = query(<idx>).map(e => (
    term: e.value.term,
    sub: e.value.sub,
    key: fold(e.value.term),
    subkey: if e.value.sub == none { "" } else { fold(e.value.sub) },
    page: counter(page).at(e.location()).first(),
    loc: e.location(),
  ))
  let sees = query(<idx-see>).map(e => (term: e.value.term, target: e.value.target, key: fold(e.value.term)))
  let all = marks + sees
  let keys = all.map(x => x.key).dedup().sorted()
  let groups = ()
  for l in keys.map(k => k.at(0)).dedup() {
    let lines = ()
    for k in keys.filter(k => k.at(0) == l) {
      let name = all.find(x => x.key == k).term
      let mine = marks.filter(m => m.key == k)
      let direct = mine.filter(m => m.sub == none)
      let pages = direct.map(m => m.page).dedup().sorted().map(p => (page: p, loc: direct.find(m => m.page == p).loc))
      let targets = sees.filter(s => s.key == k).map(s => s.target)
      let see = if targets.len() > 0 { [, #emph[see] #targets.join("; ")] } else { [] }
      let pagepart = if pages.len() > 0 { [, #page-links(pages)] } else { [] }
      lines.push([#name#pagepart#see])
      let subs = mine.filter(m => m.sub != none)
      for sk in subs.map(m => m.subkey).dedup().sorted() {
        let sm = subs.filter(m => m.subkey == sk)
        let spages = sm.map(m => m.page).dedup().sorted().map(p => (page: p, loc: sm.find(m => m.page == p).loc))
        lines.push(pad(left: 1.2em)[#sm.at(0).sub, #page-links(spages)])
      }
    }
    groups.push(block(breakable: false, width: 100%)[
      #text(weight: "bold", size: 11pt)[#upper(l)]
      #v(0.35em)
      #stack(dir: ttb, spacing: 0.3em, ..lines)
    ])
  }
  columns(2, gutter: 1.2cm)[
    #set par(justify: false)
    #set text(size: 9.5pt)
    #stack(dir: ttb, spacing: 1.1em, ..groups)
  ]
}
