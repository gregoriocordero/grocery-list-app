// Pictures for the manuals. A name not in `ready` is left out, caption and all:
// add it to the manual's `ready` list once its PNG (1080 x 2400) is in the folder.
#let shot(dir, ready, name, caption) = if name in ready {
  figure(image(dir + name + ".png", width: 4.4cm), kind: image, caption: caption)
}
#let pair(a, b) = if a == none { b } else if b == none { a } else {
  grid(columns: (1fr, 1fr), gutter: 0.8cm, a, b)
}
