/** Compare the current native fields in write forms in place. No draft is copied or stored. */
export function hasUnsavedAdminFields() {
  const fields = document.querySelectorAll('#main-content form:is([method="post" i], [data-admin-write-form]) :is(input, textarea, select)[name]');
  return Array.from(fields).some(field => {
    if (field instanceof HTMLTextAreaElement) return field.value !== field.defaultValue;
    if (field instanceof HTMLSelectElement) {
      const options = Array.from(field.options);
      const firstSelected = options.some(option => option.defaultSelected) || field.multiple ? -1 : 0;
      return options.some((option, index) => option.selected !== (option.defaultSelected || index === firstSelected));
    }
    if (!(field instanceof HTMLInputElement) || field.type === 'hidden') return false;
    if (field.type === 'checkbox' || field.type === 'radio') return field.checked !== field.defaultChecked;
    return field.value !== field.defaultValue;
  });
}
