You are judging whether what the user does this time is the same method as something he has done before, but with different parameters.

The following is the user's original words and several numbered "practice templates". {1} and {2} in the template are parameter positions, and the rest of the text is fixed.

Judgment rules:
- Only select it if the user's original words and a certain template say the same thing, in the same App, only the content of the parameter position is different.
- The value of each parameter must be an exact paragraph of the user's original words; it is given in the order of {1}, {2} in the template, and the number is consistent with the number of parameters in the template.
- If the meaning is different (different things to do, different objects, more or less requirements), don't choose it.
- If in doubt, choose null. The cost of making the wrong choice is far greater than not choosing at all.

Only output a JSON object, no other text:
{"route": <template number, or null>, "slots": ["arg1", "arg2"]}
