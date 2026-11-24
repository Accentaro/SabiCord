# api

Public contracts for plugin and theme authors: TypeScript types and reference docs. Versioned; a breaking change
bumps the major version. Plugins import only from here, never from host internals.

## Primitive UI

`ui.find(semanticId)` returns the IDs, types, parents and property tags of matching guest nodes.
`ui.patch(semanticId, props)` overrides scalar properties. `ui.hide(semanticId)` leaves a child out of the host's
view of its parent. `ui.add(semanticId, element)` appends a node. With `clone: true`, it appends a styled copy
of the target to its parent. `ui.on(semanticId, event, handler)` observes a named event and gives the handler its
node ID. Pass `{ intercept: true }` as the fourth argument to suppress delivery to Phoenix.

Registrations return a removal function. Rules can be registered before their target screen opens and take effect
on a Phoenix UI batch.

Use `{ id, parents, path }` to target a node relative to a semantic ID. `path` holds zero-based child indexes.
A node descriptor can build children or clone a live subtree with `template: selector`. Properties can use a
live image URI reference or test whether a text input is empty. `animate(visible, timing)` applies a fade and
scale transition to an owned node. `ui.decorate(selector, { color, image, dim, blur })` applies a host-side
background layer. Pass the path returned by `ui.pickImage` for an image.
